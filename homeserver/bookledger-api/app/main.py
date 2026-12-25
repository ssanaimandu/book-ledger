from __future__ import annotations

import hashlib
import io
import json
import re
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

import httpx
from fastapi import Depends, FastAPI, File, Header, HTTPException, Query, Request, UploadFile, status
from fastapi.responses import FileResponse
from PIL import Image, UnidentifiedImageError

from app.admin_routes import build_admin_router
from app.auth import (
    AdminSessionManager,
    SlidingWindowRateLimiter,
    extract_bearer_token,
    hash_token,
    resolve_optional_user,
    verify_bearer_token,
)
from app.config import Settings
from app.db import Database
from app.services.book_lookup import BookLookupService, normalize_isbn13
from app.services.litellm_client import LiteLLMClient
from app.services.runtime_config import RuntimeConfigProvider

KST = timezone(timedelta(hours=9))
BACKUP_FILENAME_RE = re.compile(r"^bookledger_backup_[0-9_]+\.(json|blbak)$")
COVER_KEY_RE = re.compile(r"^[a-zA-Z0-9_-]{4,80}$")
ENCRYPTED_BACKUP_MAGIC = b"BLBK"

FORMAT_TO_MEDIA_TYPE = {
    "JPEG": ("image/jpeg", ".jpg"),
    "PNG": ("image/png", ".png"),
    "WEBP": ("image/webp", ".webp"),
}


def _validate_image_bytes(raw: bytes, max_bytes: int) -> tuple[str, str]:
    if not raw:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Empty image payload.")
    if len(raw) > max_bytes:
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail=f"Image exceeds max upload size ({max_bytes} bytes).",
        )
    try:
        with Image.open(io.BytesIO(raw)) as img:
            img.verify()
            fmt = (img.format or "").upper()
    except (UnidentifiedImageError, OSError, SyntaxError) as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid image file."
        ) from exc
    if fmt not in FORMAT_TO_MEDIA_TYPE:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Unsupported image format: {fmt or 'unknown'} (allowed: JPEG, PNG, WEBP).",
        )
    return FORMAT_TO_MEDIA_TYPE[fmt]


def create_app(
    settings: Settings | None = None,
    lookup_service: BookLookupService | None = None,
    litellm_client: LiteLLMClient | None = None,
) -> FastAPI:
    cfg = settings or Settings.from_env()
    db = Database(cfg.db_path, cfg.backups_dir, cfg.covers_dir)
    runtime_cfg = RuntimeConfigProvider(cfg, db)
    session_manager = AdminSessionManager(cfg.admin_password)
    rate_limiter = SlidingWindowRateLimiter(window_seconds=60.0)
    env_user_tokens = cfg.resolved_user_tokens()

    state: dict[str, Any] = {
        "http": None,
        "lookup": lookup_service,
        "litellm": litellm_client,
    }

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        await db.connect()
        await runtime_cfg.reload()
        http_client = httpx.AsyncClient(follow_redirects=True)
        state["http"] = http_client
        if state["lookup"] is None:
            state["lookup"] = BookLookupService(
                http_client=http_client,
                db=db,
                nl_api_key=cfg.nl_api_key,
                google_books_api_key=cfg.google_books_api_key,
                nl_api_key_provider=lambda: runtime_cfg.effective.nl_api_key,
                google_books_api_key_provider=lambda: runtime_cfg.effective.google_books_api_key,
            )
        if state["litellm"] is None:
            state["litellm"] = LiteLLMClient(
                http_client=http_client,
                base_url=cfg.litellm_base_url,
                master_key=cfg.litellm_master_key,
                vision_model=cfg.litellm_vision_model,
                vision_model_provider=lambda: runtime_cfg.effective.litellm_vision_model,
            )
        try:
            yield
        finally:
            await http_client.aclose()
            await db.close()

    app = FastAPI(title="BookLedger HomeServer API", version=cfg.app_version, lifespan=lifespan)

    async def resolve_authenticated_user(authorization: str | None) -> str | None:
        provided = extract_bearer_token(authorization)
        if not provided:
            return None
        # Check DB users first (supports instant create/disable/rotate)
        db_user = await db.get_user_by_token_hash(hash_token(provided))
        if db_user is not None:
            if not db_user["isActive"]:
                return None
            await db.touch_user_last_used(db_user["userId"])
            return str(db_user["userId"])
        # Fallback to static .env tokens
        ok, env_uid = resolve_optional_user(authorization, env_user_tokens)
        return env_uid if ok else None

    async def require_auth(authorization: str | None = Header(default=None)) -> str:
        provided = extract_bearer_token(authorization)
        if not provided:
            # Delegate consistent 503/401 behavior
            if not env_user_tokens and not (await db.list_users()):
                raise HTTPException(
                    status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                    detail="Server API token is not configured.",
                )
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Missing or invalid Authorization header.",
                headers={"WWW-Authenticate": "Bearer"},
            )
        user_id = await resolve_authenticated_user(authorization)
        if user_id is None:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or disabled API token.",
                headers={"WWW-Authenticate": "Bearer"},
            )
        rate_limiter.check(f"general:{user_id}", runtime_cfg.effective.rate_limit_per_min)
        return user_id

    async def require_vision_rate_limit(user_id: str = Depends(require_auth)) -> str:
        rate_limiter.check(f"vision:{user_id}", runtime_cfg.effective.vision_rate_limit_per_min)
        return user_id

    app.include_router(
        build_admin_router(
            cfg=cfg,
            db=db,
            runtime_cfg=runtime_cfg,
            session_manager=session_manager,
            rate_limiter=rate_limiter,
            state=state,
        )
    )

    @app.get("/api/health")
    async def health(authorization: str | None = Header(default=None)) -> dict[str, Any]:
        litellm_status = await state["litellm"].check_health()
        authenticated: bool | None = None
        user_id: str | None = None
        if authorization:
            user_id = await resolve_authenticated_user(authorization)
            authenticated = user_id is not None
        return {
            "status": "ok",
            "version": cfg.app_version,
            "litellm": litellm_status,
            "nl_api_configured": bool(runtime_cfg.effective.nl_api_key),
            "authenticated": authenticated,
            "userId": user_id,
            "timestamp": datetime.now(KST).isoformat(timespec="seconds"),
        }

    @app.get("/api/books/isbn/{isbn}", dependencies=[Depends(require_auth)])
    async def get_book_by_isbn(isbn: str) -> dict[str, Any]:
        isbn13 = normalize_isbn13(isbn)
        if not isbn13:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid ISBN. Provide a 10- or 13-digit ISBN.",
            )
        book, cache_hit = await state["lookup"].find_by_isbn(isbn13)
        if book is None:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Book not found for ISBN {isbn13}.",
            )
        return {**book, "cacheHit": cache_hit}

    @app.get("/api/books/search", dependencies=[Depends(require_auth)])
    async def search_books(
        q: str = Query(..., min_length=1, max_length=200),
        author: str | None = Query(default=None, max_length=120),
        limit: int = Query(default=10, ge=1, le=20),
    ) -> dict[str, Any]:
        items = await state["lookup"].search_by_query(q, author=author, limit=limit)
        return {"query": q, "author": author, "items": items}

    @app.post(
        "/api/books/recognize-cover",
        dependencies=[Depends(require_auth), Depends(require_vision_rate_limit)],
    )
    async def recognize_cover(image: UploadFile = File(...)) -> dict[str, Any]:
        max_upload = runtime_cfg.effective.max_upload_bytes
        raw = await image.read(max_upload + 1)
        mime_type, _ = _validate_image_bytes(raw, max_upload)
        try:
            extracted, model_used = await state["litellm"].extract_book_query(raw, mime_type=mime_type)
        except Exception as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"Cover recognition failed: {exc}",
            ) from exc

        candidates = await state["lookup"].search_by_query(
            extracted["title"],
            author=extracted.get("author"),
            limit=10,
        )
        return {
            "extractedQuery": extracted,
            "modelUsed": model_used,
            "candidates": candidates,
        }

    @app.post("/api/backups", status_code=status.HTTP_201_CREATED)
    async def upload_backup(
        request: Request,
        mode: str = Query(default="manual", pattern="^(auto|manual)$"),
        user_id: str = Depends(require_auth),
        x_bookledger_book_count: str | None = Header(default=None),
        x_bookledger_schema_version: str | None = Header(default=None),
        x_bookledger_app_version: str | None = Header(default=None),
    ) -> dict[str, Any]:
        eff = runtime_cfg.effective
        raw = await request.body()
        if not raw:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Empty backup body.")
        if len(raw) > eff.max_backup_bytes:
            raise HTTPException(
                status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                detail=f"Backup exceeds max upload size ({eff.max_backup_bytes} bytes).",
            )

        is_encrypted = raw.startswith(ENCRYPTED_BACKUP_MAGIC)
        if is_encrypted:
            def _parse_int_header(val: str | None, default: int) -> int:
                if val is None:
                    return default
                try:
                    return max(0, int(val.strip()))
                except ValueError:
                    return default

            book_count = _parse_int_header(x_bookledger_book_count, 0)
            schema_version = max(1, _parse_int_header(x_bookledger_schema_version, 1))
            app_version = (x_bookledger_app_version or "unknown").strip()[:40] or "unknown"
            ext = ".blbak"
        else:
            try:
                envelope = json.loads(raw.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid JSON backup payload."
                ) from exc

            if not isinstance(envelope, dict):
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST, detail="Backup root must be a JSON object."
                )

            counts = envelope.get("counts") if isinstance(envelope.get("counts"), dict) else {}
            data = envelope.get("data") if isinstance(envelope.get("data"), dict) else {}
            books_list = data.get("books") if isinstance(data.get("books"), list) else []
            book_count = int(counts.get("books") if isinstance(counts.get("books"), int) else len(books_list))
            schema_version = int(envelope.get("db_schema_version") or envelope.get("dbSchemaVersion") or 1)
            app_version = str(envelope.get("app_version") or envelope.get("appVersion") or "unknown")[:40]
            ext = ".json"

        if mode == "auto" and book_count == 0 and await db.count_valid_backups(user_id) > 0:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Refusing empty (0-book) auto backup over existing valid snapshots.",
            )

        now = datetime.now(KST)
        digest = hashlib.sha256(raw).hexdigest()
        filename = f"bookledger_backup_{now.strftime('%Y%m%d_%H%M%S_%f')}{ext}"
        dest = db.user_backups_dir(user_id) / filename
        dest.write_bytes(raw)

        meta = await db.insert_backup_snapshot(
            user_id=user_id,
            filename=filename,
            source_mode=mode,
            schema_version=schema_version,
            app_version=app_version,
            book_count=book_count,
            size_bytes=len(raw),
            sha256=digest,
            max_snapshots=eff.max_backup_snapshots,
        )
        return meta

    @app.get("/api/backups")
    async def list_backups(user_id: str = Depends(require_auth)) -> dict[str, Any]:
        return {"userId": user_id, "snapshots": await db.list_backup_snapshots(user_id)}

    def _backup_file_response(path: Path, filename: str) -> FileResponse:
        media_type = "application/octet-stream" if filename.endswith(".blbak") else "application/json"
        return FileResponse(path, media_type=media_type, filename=filename)

    @app.get("/api/backups/latest")
    async def get_latest_backup(user_id: str = Depends(require_auth)) -> FileResponse:
        meta = await db.get_latest_backup_snapshot(user_id)
        if meta is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="No backup snapshots found.")
        path = db.resolve_backup_path(user_id, meta["filename"])
        if not path.exists():
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Backup file missing.")
        return _backup_file_response(path, meta["filename"])

    @app.get("/api/backups/{filename}")
    async def get_backup_by_name(filename: str, user_id: str = Depends(require_auth)) -> FileResponse:
        if not BACKUP_FILENAME_RE.match(filename):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid backup filename.")
        meta = await db.get_backup_snapshot_by_name(user_id, filename)
        if meta is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Backup snapshot not found.")
        path = db.resolve_backup_path(user_id, meta["filename"])
        if not path.exists():
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Backup file missing.")
        return _backup_file_response(path, meta["filename"])

    @app.put("/api/covers/{cover_key}")
    async def put_cover(
        cover_key: str,
        request: Request,
        user_id: str = Depends(require_auth),
    ) -> dict[str, Any]:
        if not COVER_KEY_RE.match(cover_key):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid coverKey format.")
        raw = await request.body()
        content_type, ext = _validate_image_bytes(raw, runtime_cfg.effective.max_upload_bytes)
        filename = f"{cover_key}{ext}"
        dest: Path = db.user_covers_dir(user_id) / filename
        dest.write_bytes(raw)
        digest = hashlib.sha256(raw).hexdigest()
        return await db.upsert_cover_file(
            user_id=user_id,
            cover_key=cover_key,
            filename=filename,
            content_type=content_type,
            size_bytes=len(raw),
            sha256=digest,
        )

    @app.get("/api/covers/{cover_key}")
    async def get_cover(cover_key: str, user_id: str = Depends(require_auth)) -> FileResponse:
        if not COVER_KEY_RE.match(cover_key):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid coverKey format.")
        meta = await db.get_cover_file(user_id, cover_key)
        if meta is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cover not found.")
        path = db.resolve_cover_path(user_id, meta["filename"])
        if not path.exists():
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cover file missing.")
        return FileResponse(path, media_type=meta["contentType"], filename=meta["filename"])

    return app


app = create_app()
