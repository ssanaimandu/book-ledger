from __future__ import annotations

import asyncio
import re
from typing import Any

from google.auth.transport import requests as google_requests
from google.oauth2 import id_token

EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
VALID_ISSUERS = ("accounts.google.com", "https://accounts.google.com")


def normalize_google_email(raw: str | None) -> str | None:
    text = (raw or "").strip().lower()
    if not text:
        return None
    if len(text) > 120 or not EMAIL_RE.match(text):
        raise ValueError(f"올바른 Google 이메일 형식이 아닙니다: {raw}")
    return text


async def verify_google_id_token(id_token_str: str, client_id: str) -> dict[str, Any]:
    if not client_id.strip():
        raise ValueError("Google OAuth client ID is not configured.")
    info = await asyncio.to_thread(
        id_token.verify_oauth2_token,
        id_token_str,
        google_requests.Request(),
        client_id.strip(),
    )
    iss = str(info.get("iss") or "")
    if iss not in VALID_ISSUERS:
        raise ValueError(f"Invalid token issuer: {iss}")
    if info.get("email_verified") is not True:
        raise ValueError("Google email is not verified.")
    email = str(info.get("email") or "").strip().lower()
    if not email:
        raise ValueError("Google token does not contain an email address.")
    return {
        "email": email,
        "name": str(info.get("name") or "").strip(),
        "sub": str(info.get("sub") or ""),
    }
