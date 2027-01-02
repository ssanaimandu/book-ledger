from __future__ import annotations

import os
import re
from dataclasses import dataclass, field
from pathlib import Path

USER_ID_RE = re.compile(r"^[a-zA-Z0-9_-]{1,32}$")
DEFAULT_GOOGLE_OAUTH_CLIENT_ID = "994423241181-p0lfalpfak9j3mrercgvfi6shvpsk6u3.apps.googleusercontent.com"


def parse_user_tokens(default_token: str, raw_user_tokens: str) -> dict[str, str]:
    tokens: dict[str, str] = {}
    cleaned_default = default_token.strip()
    if cleaned_default:
        tokens["default"] = cleaned_default

    for entry in raw_user_tokens.split(","):
        item = entry.strip()
        if not item or ":" not in item:
            continue
        user_id, tok = item.split(":", 1)
        uid = user_id.strip()
        secret = tok.strip()
        if USER_ID_RE.match(uid) and secret:
            tokens[uid] = secret
    return tokens


@dataclass(frozen=True)
class Settings:
    api_token: str
    admin_password: str = ""
    reset_admin_password: bool = False
    user_tokens: dict[str, str] = field(default_factory=dict)
    litellm_base_url: str = "http://127.0.0.1:4000/v1"
    litellm_master_key: str = ""
    litellm_vision_model: str = "book-cover-vision"
    litellm_report_model: str = "book-report-text"
    nl_api_key: str = ""
    google_books_api_key: str = ""
    google_oauth_client_id: str = DEFAULT_GOOGLE_OAUTH_CLIENT_ID
    database_url: str = ""
    data_dir: Path = Path("/app/data")
    max_backup_snapshots: int = 30
    max_upload_bytes: int = 5 * 1024 * 1024
    max_backup_bytes: int = 25 * 1024 * 1024
    rate_limit_per_min: int = 60
    vision_rate_limit_per_min: int = 15
    app_version: str = "1.0.0"

    def resolved_user_tokens(self) -> dict[str, str]:
        if self.user_tokens:
            return self.user_tokens
        cleaned = self.api_token.strip()
        return {"default": cleaned} if cleaned else {}

    @property
    def db_path(self) -> Path:
        return self.data_dir / "bookledger.db"

    @property
    def backups_dir(self) -> Path:
        return self.data_dir / "backups"

    @property
    def covers_dir(self) -> Path:
        return self.data_dir / "covers"

    @classmethod
    def from_env(cls) -> "Settings":
        api_token = os.getenv("BOOKLEDGER_API_TOKEN", "").strip()
        raw_user_tokens = os.getenv("BOOKLEDGER_USER_TOKENS", "").strip()
        reset_admin_password = os.getenv("BOOKLEDGER_RESET_ADMIN_PASSWORD", "").strip().lower() in (
            "1",
            "true",
            "yes",
            "on",
        )
        return cls(
            api_token=api_token,
            admin_password=os.getenv("BOOKLEDGER_ADMIN_PASSWORD", "").strip(),
            reset_admin_password=reset_admin_password,
            user_tokens=parse_user_tokens(api_token, raw_user_tokens),
            litellm_base_url=os.getenv("LITELLM_BASE_URL", "http://127.0.0.1:4000/v1").rstrip("/"),
            litellm_master_key=os.getenv("LITELLM_MASTER_KEY", "").strip(),
            litellm_vision_model=os.getenv("LITELLM_VISION_MODEL", "book-cover-vision").strip() or "book-cover-vision",
            litellm_report_model=os.getenv("LITELLM_REPORT_MODEL", "book-report-text").strip() or "book-report-text",
            nl_api_key=os.getenv("NL_API_KEY", "").strip(),
            google_books_api_key=os.getenv("GOOGLE_BOOKS_API_KEY", "").strip(),
            google_oauth_client_id=os.getenv("GOOGLE_OAUTH_CLIENT_ID", DEFAULT_GOOGLE_OAUTH_CLIENT_ID).strip(),
            database_url=os.getenv("DATABASE_URL", "").strip(),
            data_dir=Path(os.getenv("DATA_DIR", "/app/data")),
            max_backup_snapshots=max(1, int(os.getenv("MAX_BACKUP_SNAPSHOTS", "30"))),
            max_upload_bytes=max(1024, int(os.getenv("MAX_UPLOAD_BYTES", str(5 * 1024 * 1024)))),
            max_backup_bytes=max(1024, int(os.getenv("MAX_BACKUP_BYTES", str(25 * 1024 * 1024)))),
            rate_limit_per_min=max(1, int(os.getenv("RATE_LIMIT_PER_MIN", "60"))),
            vision_rate_limit_per_min=max(1, int(os.getenv("VISION_RATE_LIMIT_PER_MIN", "15"))),
            app_version=os.getenv("APP_VERSION", "1.0.0").strip() or "1.0.0",
        )
