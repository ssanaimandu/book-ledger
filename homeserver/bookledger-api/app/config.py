from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Settings:
    api_token: str
    litellm_base_url: str = "http://127.0.0.1:4000/v1"
    litellm_master_key: str = ""
    litellm_vision_model: str = "book-cover-vision"
    nl_api_key: str = ""
    google_books_api_key: str = ""
    data_dir: Path = Path("/app/data")
    max_backup_snapshots: int = 30
    max_upload_bytes: int = 5 * 1024 * 1024
    max_backup_bytes: int = 25 * 1024 * 1024
    rate_limit_per_min: int = 60
    vision_rate_limit_per_min: int = 15
    app_version: str = "1.0.0"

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
        return cls(
            api_token=os.getenv("BOOKLEDGER_API_TOKEN", "").strip(),
            litellm_base_url=os.getenv("LITELLM_BASE_URL", "http://127.0.0.1:4000/v1").rstrip("/"),
            litellm_master_key=os.getenv("LITELLM_MASTER_KEY", "").strip(),
            litellm_vision_model=os.getenv("LITELLM_VISION_MODEL", "book-cover-vision").strip() or "book-cover-vision",
            nl_api_key=os.getenv("NL_API_KEY", "").strip(),
            google_books_api_key=os.getenv("GOOGLE_BOOKS_API_KEY", "").strip(),
            data_dir=Path(os.getenv("DATA_DIR", "/app/data")),
            max_backup_snapshots=max(1, int(os.getenv("MAX_BACKUP_SNAPSHOTS", "30"))),
            max_upload_bytes=max(1024, int(os.getenv("MAX_UPLOAD_BYTES", str(5 * 1024 * 1024)))),
            max_backup_bytes=max(1024, int(os.getenv("MAX_BACKUP_BYTES", str(25 * 1024 * 1024)))),
            rate_limit_per_min=max(1, int(os.getenv("RATE_LIMIT_PER_MIN", "60"))),
            vision_rate_limit_per_min=max(1, int(os.getenv("VISION_RATE_LIMIT_PER_MIN", "15"))),
            app_version=os.getenv("APP_VERSION", "1.0.0").strip() or "1.0.0",
        )
