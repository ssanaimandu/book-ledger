from __future__ import annotations

import hashlib
import hmac
import secrets
import threading
import time
from collections import deque

from fastapi import HTTPException, status

ADMIN_COOKIE_NAME = "bl_admin_session"
ADMIN_SESSION_TTL_SECONDS = 12 * 60 * 60


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def generate_user_token() -> str:
    return f"bl-{secrets.token_hex(24)}"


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
    """Stateless HMAC-SHA256 signed session cookie derived from BOOKLEDGER_ADMIN_PASSWORD."""

    def __init__(self, admin_password: str, ttl_seconds: int = ADMIN_SESSION_TTL_SECONDS) -> None:
        self._admin_password = admin_password.strip()
        self._ttl_seconds = ttl_seconds
        self._signing_key = (
            hashlib.sha256(f"bookledger-admin-session:{self._admin_password}".encode("utf-8")).digest()
            if self._admin_password
            else b""
        )

    @property
    def is_configured(self) -> bool:
        return bool(self._admin_password)

    def verify_password(self, provided: str) -> bool:
        if not self._admin_password or not provided:
            return False
        return hmac.compare_digest(provided, self._admin_password)

    def issue_token(self) -> str:
        exp = int(time.time()) + self._ttl_seconds
        nonce = secrets.token_hex(8)
        payload = f"{exp}.{nonce}"
        sig = hmac.new(self._signing_key, payload.encode("ascii"), hashlib.sha256).hexdigest()
        return f"{payload}.{sig}"

    def verify_token(self, cookie_value: str | None) -> bool:
        if not self.is_configured or not cookie_value:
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
        expected_sig = hmac.new(self._signing_key, payload.encode("ascii"), hashlib.sha256).hexdigest()
        return hmac.compare_digest(provided_sig, expected_sig)


class SlidingWindowRateLimiter:
    """In-memory per-bucket sliding window limiter (single-worker safe)."""

    def __init__(self, window_seconds: float = 60.0) -> None:
        self._window_seconds = window_seconds
        self._buckets: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def check(self, bucket: str, limit: int) -> None:
        now = time.monotonic()
        cutoff = now - self._window_seconds
        with self._lock:
            q = self._buckets.setdefault(bucket, deque())
            while q and q[0] <= cutoff:
                q.popleft()
            if len(q) >= limit:
                retry_after = max(1, int(self._window_seconds - (now - q[0])))
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    detail="Rate limit exceeded. Please try again shortly.",
                    headers={"Retry-After": str(retry_after)},
                )
            q.append(now)
