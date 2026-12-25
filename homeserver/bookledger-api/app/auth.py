from __future__ import annotations

import hashlib
import hmac
import secrets
import threading
import time
from collections import deque
from typing import Callable

from fastapi import HTTPException, status

ADMIN_COOKIE_NAME = "bl_admin_session"
ADMIN_SESSION_TTL_SECONDS = 12 * 60 * 60
PBKDF2_ITERATIONS = 120_000


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def generate_user_token() -> str:
    return f"bl-{secrets.token_hex(24)}"


def hash_admin_password(password: str) -> str:
    salt = secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), bytes.fromhex(salt), PBKDF2_ITERATIONS)
    return f"pbkdf2_sha256${PBKDF2_ITERATIONS}${salt}${dk.hex()}"


def verify_admin_password_hash(password: str, stored_hash: str) -> bool:
    parts = stored_hash.split("$")
    if len(parts) != 4 or parts[0] != "pbkdf2_sha256":
        return False
    try:
        iters = int(parts[1])
        salt = bytes.fromhex(parts[2])
        expected = bytes.fromhex(parts[3])
    except ValueError:
        return False
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, iters)
    return hmac.compare_digest(dk, expected)


def _match_user(provided: str, user_tokens: dict[str, str]) -> str | None:
    matched: str | None = None
    for user_id, expected in user_tokens.items():
        if expected and hmac.compare_digest(provided, expected):
            matched = user_id
    return matched


def extract_bearer_token(authorization: str | None) -> str | None:
    if not authorization or not authorization.startswith("Bearer "):
        return None
    token = authorization[len("Bearer "):].strip()
    return token or None


def verify_bearer_token(authorization: str | None, user_tokens: dict[str, str]) -> str:
    if not user_tokens:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Server API token is not configured.",
        )
    provided = extract_bearer_token(authorization)
    if not provided:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing or invalid Authorization header.",
            headers={"WWW-Authenticate": "Bearer"},
        )
    matched_user = _match_user(provided, user_tokens)
    if matched_user is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid API token.",
            headers={"WWW-Authenticate": "Bearer"},
        )
    return matched_user


def resolve_optional_user(
    authorization: str | None, user_tokens: dict[str, str]
) -> tuple[bool | None, str | None]:
    """For /api/health: returns (authenticated, user_id). (None, None) if no header sent."""
    if not authorization:
        return None, None
    provided = extract_bearer_token(authorization)
    if not provided or not user_tokens:
        return False, None
    matched = _match_user(provided, user_tokens)
    return (matched is not None), matched


class AdminSessionManager:
    """Stateless HMAC-SHA256 signed session cookie derived from runtime password hash or .env password."""

    def __init__(
        self,
        admin_password: str,
        ttl_seconds: int = ADMIN_SESSION_TTL_SECONDS,
        password_hash_provider: Callable[[], str] | None = None,
    ) -> None:
        self._env_password = admin_password.strip()
        self._ttl_seconds = ttl_seconds
        self._password_hash_provider = password_hash_provider

    def _current_hash_override(self) -> str:
        if self._password_hash_provider is None:
            return ""
        return str(self._password_hash_provider() or "").strip()

    def _signing_key(self) -> bytes:
        material = self._current_hash_override() or self._env_password
        if not material:
            return b""
        return hashlib.sha256(f"bookledger-admin-session:{material}".encode("utf-8")).digest()

    @property
    def is_configured(self) -> bool:
        return bool(self._current_hash_override() or self._env_password)

    def verify_password(self, provided: str) -> bool:
        if not provided:
            return False
        pw_hash = self._current_hash_override()
        if pw_hash:
            return verify_admin_password_hash(provided, pw_hash)
        if not self._env_password:
            return False
        return hmac.compare_digest(provided, self._env_password)

    def issue_token(self) -> str:
        key = self._signing_key()
        exp = int(time.time()) + self._ttl_seconds
        nonce = secrets.token_hex(8)
        payload = f"{exp}.{nonce}"
        sig = hmac.new(key, payload.encode("ascii"), hashlib.sha256).hexdigest()
        return f"{payload}.{sig}"

    def verify_token(self, cookie_value: str | None) -> bool:
        key = self._signing_key()
        if not key or not cookie_value:
            return False
        parts = cookie_value.split(".")
        if len(parts) != 3:
            return False
        exp_str, nonce, provided_sig = parts
        if not exp_str.isdigit() or not nonce:
            return False
        if int(exp_str) <= int(time.time()):
            return False
        payload = f"{exp_str}.{nonce}"
        expected_sig = hmac.new(key, payload.encode("ascii"), hashlib.sha256).hexdigest()
        return hmac.compare_digest(provided_sig, expected_sig)


class SlidingWindowRateLimiter:
    """In-memory per-bucket sliding window limiter (single-worker safe)."""

    def __init__(self, window_seconds: float = 60.0) -> None:
        self._window_seconds = window_seconds
        self._buckets: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def check(self, bucket: str, limit: int, window_seconds: float | None = None) -> None:
        window = window_seconds if window_seconds is not None else self._window_seconds
        now = time.monotonic()
        cutoff = now - window
        with self._lock:
            q = self._buckets.setdefault(bucket, deque())
            while q and q[0] <= cutoff:
                q.popleft()
            if len(q) >= limit:
                retry_after = max(1, int(window - (now - q[0])))
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    detail="Rate limit exceeded. Please try again shortly.",
                    headers={"Retry-After": str(retry_after)},
                )
            q.append(now)
