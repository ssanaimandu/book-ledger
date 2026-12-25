from __future__ import annotations

import hmac
import threading
import time
from collections import deque

from fastapi import HTTPException, status


def _match_user(provided: str, user_tokens: dict[str, str]) -> str | None:
    matched: str | None = None
    for user_id, expected in user_tokens.items():
        if expected and hmac.compare_digest(provided, expected):
            matched = user_id
    return matched


def verify_bearer_token(authorization: str | None, user_tokens: dict[str, str]) -> str:
    if not user_tokens:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Server API token is not configured.",
        )
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing or invalid Authorization header.",
            headers={"WWW-Authenticate": "Bearer"},
        )
    provided = authorization[len("Bearer "):].strip()
    matched_user = _match_user(provided, user_tokens) if provided else None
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
    if not authorization.startswith("Bearer "):
        return False, None
    provided = authorization[len("Bearer "):].strip()
    if not provided or not user_tokens:
        return False, None
    matched = _match_user(provided, user_tokens)
    return (matched is not None), matched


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
