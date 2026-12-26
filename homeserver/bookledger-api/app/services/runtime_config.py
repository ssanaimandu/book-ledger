from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from app.config import Settings
from app.db import Database

ALLOWED_RUNTIME_KEYS = (
    "nl_api_key",
    "google_books_api_key",
    "google_oauth_client_id",
    "litellm_vision_model",
    "litellm_report_model",
    "vision_model_priority",
    "report_model_priority",
    "max_backup_snapshots",
    "max_backup_bytes",
    "max_upload_bytes",
    "rate_limit_per_min",
    "vision_rate_limit_per_min",
    "webhook_url",
    "webhook_events",
)

INTERNAL_KEYS = {"admin_password_hash", "default_user_google_email"}
SECRET_KEYS = {"nl_api_key", "google_books_api_key", "webhook_url"}
DEFAULT_WEBHOOK_EVENTS = "login_fail,litellm_error,backup_done,signup_request"
DEFAULT_VISION_MODEL_PRIORITY = "gemini-flash,gemini-flash-lite,gemma-vision,openrouter-free-vision"
DEFAULT_REPORT_MODEL_PRIORITY = "gemini-flash,gemini-flash-lite,gemma-vision"


def _parse_model_list(raw: str, fallback: str) -> tuple[str, ...]:
    items: list[str] = []
    seen: set[str] = set()
    for part in raw.replace("\n", ",").split(","):
        cleaned = part.strip()
        if cleaned and cleaned not in seen:
            seen.add(cleaned)
            items.append(cleaned)
    if items:
        return tuple(items)
    if raw != fallback:
        return _parse_model_list(fallback, fallback)
    return ()


@dataclass(frozen=True)
class EffectiveRuntimeConfig:
    nl_api_key: str
    google_books_api_key: str
    google_oauth_client_id: str
    default_user_google_email: str
    litellm_vision_model: str
    litellm_report_model: str
    vision_model_priority: tuple[str, ...]
    report_model_priority: tuple[str, ...]
    max_backup_snapshots: int
    max_backup_bytes: int
    max_upload_bytes: int
    rate_limit_per_min: int
    vision_rate_limit_per_min: int
    webhook_url: str
    webhook_events: set[str]
    admin_password_hash: str


class RuntimeConfigProvider:
    """Merges .env Settings defaults with runtime DB overrides from /admin."""

    def __init__(self, settings: Settings, db: Database) -> None:
        self._settings = settings
        self._db = db
        self._overrides: dict[str, str] = {}

    async def reload(self) -> None:
        self._overrides = await self._db.get_all_runtime_settings()

    def _str(self, key: str, default: str) -> str:
        return self._overrides[key] if key in self._overrides else default

    def _int(self, key: str, default: int, minimum: int = 1) -> int:
        raw = self._overrides.get(key)
        if raw is None:
            return default
        try:
            return max(minimum, int(raw))
        except ValueError:
            return default

    @property
    def effective(self) -> EffectiveRuntimeConfig:
        s = self._settings
        raw_events = self._str("webhook_events", DEFAULT_WEBHOOK_EVENTS)
        events = {e.strip() for e in raw_events.split(",") if e.strip()}
        return EffectiveRuntimeConfig(
            nl_api_key=self._str("nl_api_key", s.nl_api_key).strip(),
            google_books_api_key=self._str("google_books_api_key", s.google_books_api_key).strip(),
            google_oauth_client_id=self._str("google_oauth_client_id", s.google_oauth_client_id).strip(),
            default_user_google_email=self._str("default_user_google_email", "").strip().lower(),
            litellm_vision_model=self._str("litellm_vision_model", s.litellm_vision_model).strip()
            or s.litellm_vision_model,
            litellm_report_model=self._str("litellm_report_model", s.litellm_report_model).strip()
            or s.litellm_report_model,
            vision_model_priority=_parse_model_list(
                self._str("vision_model_priority", DEFAULT_VISION_MODEL_PRIORITY),
                DEFAULT_VISION_MODEL_PRIORITY,
            ),
            report_model_priority=_parse_model_list(
                self._str("report_model_priority", DEFAULT_REPORT_MODEL_PRIORITY),
                DEFAULT_REPORT_MODEL_PRIORITY,
            ),
            max_backup_snapshots=self._int("max_backup_snapshots", s.max_backup_snapshots, 1),
            max_backup_bytes=self._int("max_backup_bytes", s.max_backup_bytes, 1024),
            max_upload_bytes=self._int("max_upload_bytes", s.max_upload_bytes, 1024),
            rate_limit_per_min=self._int("rate_limit_per_min", s.rate_limit_per_min, 1),
            vision_rate_limit_per_min=self._int("vision_rate_limit_per_min", s.vision_rate_limit_per_min, 1),
            webhook_url=self._str("webhook_url", "").strip(),
            webhook_events=events,
            admin_password_hash=self._str("admin_password_hash", "").strip(),
        )

    def _override_flag(self, key: str) -> bool:
        return key in self._overrides

    def to_admin_view(self) -> dict[str, Any]:
        eff = self.effective
        return {
            "nl_api_key": {
                "configured": bool(eff.nl_api_key),
                "preview": _mask_secret(eff.nl_api_key),
                "overridden": self._override_flag("nl_api_key"),
                "isSecret": True,
            },
            "google_books_api_key": {
                "configured": bool(eff.google_books_api_key),
                "preview": _mask_secret(eff.google_books_api_key),
                "overridden": self._override_flag("google_books_api_key"),
                "isSecret": True,
            },
            "google_oauth_client_id": {
                "value": eff.google_oauth_client_id,
                "default": self._settings.google_oauth_client_id,
                "overridden": self._override_flag("google_oauth_client_id"),
            },
            "litellm_vision_model": {
                "value": eff.litellm_vision_model,
                "default": self._settings.litellm_vision_model,
                "overridden": self._override_flag("litellm_vision_model"),
            },
            "litellm_report_model": {
                "value": eff.litellm_report_model,
                "default": self._settings.litellm_report_model,
                "overridden": self._override_flag("litellm_report_model"),
            },
            "vision_model_priority": {
                "value": list(eff.vision_model_priority),
                "default": list(_parse_model_list(DEFAULT_VISION_MODEL_PRIORITY, DEFAULT_VISION_MODEL_PRIORITY)),
                "overridden": self._override_flag("vision_model_priority"),
            },
            "report_model_priority": {
                "value": list(eff.report_model_priority),
                "default": list(_parse_model_list(DEFAULT_REPORT_MODEL_PRIORITY, DEFAULT_REPORT_MODEL_PRIORITY)),
                "overridden": self._override_flag("report_model_priority"),
            },
            "max_backup_snapshots": {
                "value": eff.max_backup_snapshots,
                "default": self._settings.max_backup_snapshots,
                "overridden": self._override_flag("max_backup_snapshots"),
            },
            "max_backup_bytes": {
                "value": eff.max_backup_bytes,
                "default": self._settings.max_backup_bytes,
                "overridden": self._override_flag("max_backup_bytes"),
            },
            "max_upload_bytes": {
                "value": eff.max_upload_bytes,
                "default": self._settings.max_upload_bytes,
                "overridden": self._override_flag("max_upload_bytes"),
            },
            "rate_limit_per_min": {
                "value": eff.rate_limit_per_min,
                "default": self._settings.rate_limit_per_min,
                "overridden": self._override_flag("rate_limit_per_min"),
            },
            "vision_rate_limit_per_min": {
                "value": eff.vision_rate_limit_per_min,
                "default": self._settings.vision_rate_limit_per_min,
                "overridden": self._override_flag("vision_rate_limit_per_min"),
            },
            "webhook_url": {
                "configured": bool(eff.webhook_url),
                "preview": _mask_secret(eff.webhook_url),
                "overridden": self._override_flag("webhook_url"),
                "isSecret": True,
            },
            "webhook_events": {
                "value": ",".join(sorted(eff.webhook_events)),
                "default": DEFAULT_WEBHOOK_EVENTS,
                "overridden": self._override_flag("webhook_events"),
            },
        }


def _mask_secret(value: str) -> str:
    if not value:
        return ""
    if len(value) <= 8:
        return "****"
    return f"{value[:4]}...{value[-4:]}"
