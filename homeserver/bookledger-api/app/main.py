from __future__ import annotations

import hashlib
import io
import json
import logging
import re
import time
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Awaitable, Callable

import httpx
from fastapi import Depends, FastAPI, File, Header, HTTPException, Query, Request, UploadFile, status
from fastapi.responses import FileResponse, JSONResponse
from PIL import Image, UnidentifiedImageError

Image.MAX_IMAGE_PIXELS = 12_000_000

_ADMIN_CSP = (
    "default-src 'self'; "
    "script-src 'self' 'unsafe-inline'; "
    "style-src 'self' 'unsafe-inline'; "
    "img-src 'self' data: blob:; "
    "connect-src 'self'; "
    "font-src 'self'; "
    "frame-ancestors 'none'; "
    "base-uri 'self'; "
    "form-action 'self'"
)
_STATE_CHANGING_METHODS = {"POST", "PUT", "PATCH", "DELETE"}
from pydantic import BaseModel, Field

from app.admin_routes import build_admin_router
from app.auth import (
    AdminSessionManager,
    SlidingWindowRateLimiter,
    extract_bearer_token,
    generate_user_token,
    hash_token,
    resolve_optional_user,
)
from app.config import Settings
from app.db import Database
from app.services.book_lookup import BookLookupService, normalize_isbn13
from app.services.google_auth import verify_google_id_token
from app.services.litellm_client import LiteLLMClient
from app.services.runtime_config import RuntimeConfigProvider
from app.services.webhook import send_webhook

logger = logging.getLogger("bookledger.api")
KST = timezone(timedelta(hours=9))
BACKUP_FILENAME_RE = re.compile(r"^bookledger_backup_[0-9_]+\.(json|blbak)$")
COVER_KEY_RE = re.compile(r"^[a-zA-Z0-9_-]{4,80}$")
YEAR_MONTH_RE = re.compile(r"^\d{4}-\d{2}$")
ENCRYPTED_BACKUP_MAGIC = b"BLBK"
STATUS_CODE_RE = re.compile(r"HTTP\s+(\d{3})")

FORMAT_TO_MEDIA_TYPE = {
    "JPEG": ("image/jpeg", ".jpg"),
    "PNG": ("image/png", ".png"),
    "WEBP": ("image/webp", ".webp"),
}


class GoogleAuthRequest(BaseModel):
    idToken: str = Field(..., min_length=20, max_length=8192)


class GoogleRegistrationRequest(BaseModel):
    idToken: str = Field(..., min_length=20, max_length=8192)
    displayName: str = Field(default="", max_length=60)
    note: str = Field(default="", max_length=200)


class FamilyShelfSyncRequest(BaseModel):
    isbns: list[str] = Field(default_factory=list, max_length=5000)


class MonthlyReportRequest(BaseModel):
    yearMonth: str = Field(..., min_length=7, max_length=7)
    totalPages: int = Field(0, ge=0)
    completedCount: int = Field(0, ge=0)
    activeDays: int = Field(0, ge=0)
    streakDays: int = Field(0, ge=0)
    topCategories: list[str] = Field(default_factory=list, max_length=5)
    completedBooks: list[str] = Field(default_factory=list, max_length=15)
    readingBooks: list[str] = Field(default_factory=list, max_length=10)
    forceRefresh: bool = False


def _extract_http_code(error: Exception) -> int | None:
    match = STATUS_CODE_RE.search(str(error))
    return int(match.group(1)) if match else None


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
    except (UnidentifiedImageError, Image.DecompressionBombError, OSError, SyntaxError) as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid or oversized image file."
        ) from exc
    if fmt not in FORMAT_TO_MEDIA_TYPE:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Unsupported image format: {fmt or 'unknown'} (allowed: JPEG, PNG, WEBP).",
        )
    return FORMAT_TO_MEDIA_TYPE[fmt]


def extract_client_ip(request: Request) -> str:
    """Resolve real client IP behind trusted local reverse proxy (Tailscale Serve/Funnel)."""
    peer = request.client.host if request.client else ""
    if peer in ("127.0.0.1", "::1", ""):
        xff = request.headers.get("x-forwarded-for", "").strip()
        if xff:
            first = xff.split(",")[0].strip()
            if first:
                return first
    return peer or "unknown"


def create_app(
    settings: Settings | None = None,
    lookup_service: BookLookupService | None = None,
    litellm_client: LiteLLMClient | None = None,
    google_token_verifier: Callable[[str, str], Awaitable[dict[str, Any]]] | None = None,
) -> FastAPI:
    cfg = settings or Settings.from_env()
    token_secret = cfg.api_token or cfg.admin_password or cfg.litellm_master_key
    db = Database(
        cfg.db_path,
        cfg.backups_dir,
        cfg.covers_dir,
        database_url=cfg.database_url,
        token_secret=token_secret,
    )
    runtime_cfg = RuntimeConfigProvider(cfg, db)
    session_manager = AdminSessionManager(
        cfg.admin_password,
        password_hash_provider=lambda: runtime_cfg.effective.admin_password_hash,
    )
    rate_limiter = SlidingWindowRateLimiter(window_seconds=60.0)
    env_user_tokens = cfg.resolved_user_tokens()
    token_verifier = google_token_verifier or verify_google_id_token

    state: dict[str, Any] = {
        "http": None,
        "lookup": lookup_service,
        "litellm": litellm_client,
    }

    async def notify_event(event_name: str, title: str, message: str) -> None:
        eff = runtime_cfg.effective
        if eff.webhook_url and event_name in eff.webhook_events:
            await send_webhook(state["http"], eff.webhook_url, title, message)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        await db.connect()
        if cfg.reset_admin_password:
            await db.delete_runtime_setting("admin_password_hash")
            logger.warning("Admin password override cleared via BOOKLEDGER_RESET_ADMIN_PASSWORD=true.")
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
                report_model=cfg.litellm_report_model,
                vision_model_provider=lambda: runtime_cfg.effective.litellm_vision_model,
                report_model_provider=lambda: runtime_cfg.effective.litellm_report_model,
                vision_priority_provider=lambda: runtime_cfg.effective.vision_model_priority,
                report_priority_provider=lambda: runtime_cfg.effective.report_model_priority,
            )
        try:
            yield
        finally:
            await http_client.aclose()
            await db.close()

    app = FastAPI(
        title="BookLedger HomeServer API",
        version=cfg.app_version,
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )

    @app.middleware("http")
    async def log_requests(request: Request, call_next):
        start = time.monotonic()
        path = request.url.path
        client_ip = extract_client_ip(request)

        # Defense-in-depth CSRF Origin check for state-changing /admin/api/* calls
        if path.startswith("/admin/api/") and request.method.upper() in _STATE_CHANGING_METHODS:
            origin = request.headers.get("origin", "").strip()
            if origin:
                from urllib.parse import urlparse
                origin_host = (urlparse(origin).netloc or "").lower()
                expected_host = (
                    request.headers.get("x-forwarded-host")
                    or request.headers.get("host")
                    or ""
                ).split(",")[0].strip().lower()
                if expected_host and origin_host != expected_host:
                    return JSONResponse(
                        status_code=status.HTTP_403_FORBIDDEN,
                        content={"detail": "Cross-origin admin request blocked."},
                    )

        response = await call_next(request)
        duration_ms = int((time.monotonic() - start) * 1000)

        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("X-Frame-Options", "DENY")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        response.headers.setdefault("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
        if path == "/admin" or path.startswith("/admin/"):
            response.headers.setdefault("Content-Security-Policy", _ADMIN_CSP)
        if request.url.scheme == "https" or request.headers.get("x-forwarded-proto") == "https":
            response.headers.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")

        should_log = (
            (path.startswith("/api/") and not (path == "/api/health" and client_ip in ("127.0.0.1", "::1")))
            or path == "/admin/api/login"
        )
        if should_log and db.is_connected:
            try:
                user_id = getattr(request.state, "user_id", None)
                detail = getattr(request.state, "log_detail", None)
                await db.insert_api_log(
                    user_id=user_id,
                    method=request.method,
                    path=path,
                    status_code=response.status_code,
                    duration_ms=duration_ms,
                    client_ip=client_ip,
                    detail=detail,
                )
            except Exception:
                pass
        return response

    async def resolve_authenticated_user(authorization: str | None) -> str | None:
        provided = extract_bearer_token(authorization)
        if not provided:
            return None
        db_user = await db.get_user_by_token_hash(hash_token(provided))
        if db_user is not None:
            if not db_user["isActive"]:
                return None
            await db.touch_user_last_used(db_user["userId"])
            return str(db_user["userId"])
        ok, env_uid = resolve_optional_user(authorization, env_user_tokens)
        return env_uid if ok else None

    async def require_auth(request: Request, authorization: str | None = Header(default=None)) -> str:
        provided = extract_bearer_token(authorization)
        if not provided:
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
        request.state.user_id = user_id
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
            notify_event=notify_event,
        )
    )

    @app.get("/api/health")
    async def health(request: Request, authorization: str | None = Header(default=None)) -> dict[str, Any]:
        litellm_status = await state["litellm"].check_health()
        authenticated: bool | None = None
        user_id: str | None = None
        if authorization:
            user_id = await resolve_authenticated_user(authorization)
            authenticated = user_id is not None
            request.state.user_id = user_id
        return {
            "status": "ok",
            "version": cfg.app_version,
            "litellm": litellm_status,
            "nl_api_configured": bool(runtime_cfg.effective.nl_api_key),
            "google_oauth_configured": bool(runtime_cfg.effective.google_oauth_client_id),
            "authenticated": authenticated,
            "userId": user_id,
            "timestamp": datetime.now(KST).isoformat(timespec="seconds"),
        }

    @app.post("/api/auth/google")
    async def auth_with_google(body: GoogleAuthRequest, request: Request) -> dict[str, Any]:
        client_ip = extract_client_ip(request)
        rate_limiter.check(f"google_auth:{client_ip}", limit=15)

        eff = runtime_cfg.effective
        if not eff.google_oauth_client_id:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Google OAuth 클라이언트 ID가 설정되지 않았습니다.",
            )

        try:
            verified = await token_verifier(body.idToken, eff.google_oauth_client_id)
        except Exception as exc:
            request.state.log_detail = "google verify failed"
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Google 로그인 검증에 실패했습니다.",
            ) from exc

        email = str(verified.get("email") or "").strip().lower()
        google_name = str(verified.get("name") or "").strip()
        if not email:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Google 계정 이메일을 확인할 수 없습니다.",
            )

        db_user = await db.get_user_by_google_email(email)
        if db_user is not None:
            if not db_user["isActive"]:
                request.state.user_id = db_user["userId"]
                request.state.log_detail = f"google disabled:{email}"
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="비활성화된 가족 계정입니다.",
                )
            token = db_user.get("tokenPlain")
            if not token:
                token = generate_user_token()
                await db.rotate_user_token(db_user["userId"], hash_token(token), f"{token[:7]}...", token)
            await db.touch_user_last_used(db_user["userId"])
            request.state.user_id = db_user["userId"]
            request.state.log_detail = f"google:{email}"
            return {
                "userId": db_user["userId"],
                "displayName": db_user["displayName"],
                "email": email,
                "apiToken": token,
                "nlApiKey": eff.nl_api_key,
            }

        default_email = eff.default_user_google_email.strip().lower()
        if default_email and email == default_email and env_user_tokens.get("default"):
            request.state.user_id = "default"
            request.state.log_detail = f"google:{email}"
            return {
                "userId": "default",
                "displayName": "기본 관리자",
                "email": email,
                "apiToken": env_user_tokens["default"],
                "nlApiKey": eff.nl_api_key,
            }

        existing_req = await db.get_registration_request_by_email(email)
        if existing_req is not None and existing_req["status"] == "pending":
            request.state.log_detail = f"google pending:{email}"
            return JSONResponse(
                status_code=status.HTTP_403_FORBIDDEN,
                content={
                    "code": "registration_pending",
                    "email": email,
                    "googleName": google_name,
                    "detail": f"가입 승인 대기 중입니다 ({email}). 홈서버 관리자가 승인한 뒤 다시 Google 로그인해 주세요.",
                },
            )
        if existing_req is not None and existing_req["status"] == "rejected":
            request.state.log_detail = f"google rejected:{email}"
            return JSONResponse(
                status_code=status.HTTP_403_FORBIDDEN,
                content={
                    "code": "registration_rejected",
                    "email": email,
                    "googleName": google_name,
                    "detail": f"가입 요청이 거절되었습니다 ({email}). 필요 시 다시 가입 신청할 수 있습니다.",
                },
            )

        request.state.log_detail = f"google unregistered:{email}"
        return JSONResponse(
            status_code=status.HTTP_403_FORBIDDEN,
            content={
                "code": "unregistered",
                "email": email,
                "googleName": google_name,
                "detail": f"등록되지 않은 Google 계정입니다 ({email}). 가입 신청을 보내면 관리자 승인 후 이용할 수 있습니다.",
            },
        )

    @app.post("/api/auth/google/register-request")
    async def request_google_registration(body: GoogleRegistrationRequest, request: Request) -> JSONResponse:
        client_ip = extract_client_ip(request)
        rate_limiter.check(f"google_register:{client_ip}", limit=5)

        eff = runtime_cfg.effective
        if not eff.google_oauth_client_id:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Google OAuth 클라이언트 ID가 설정되지 않았습니다.",
            )

        try:
            verified = await token_verifier(body.idToken, eff.google_oauth_client_id)
        except Exception as exc:
            request.state.log_detail = "google register verify failed"
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Google 로그인 검증에 실패했습니다.",
            ) from exc

        email = str(verified.get("email") or "").strip().lower()
        google_name = str(verified.get("name") or "").strip()
        if not email:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Google 계정 이메일을 확인할 수 없습니다.",
            )

        default_email = eff.default_user_google_email.strip().lower()
        if (default_email and email == default_email) or (await db.get_user_by_google_email(email)) is not None:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="이미 등록된 Google 계정입니다. Google 로그인을 진행해 주세요.",
            )

        display_name = (body.displayName.strip() or google_name or email.split("@")[0])[:60]
        note = body.note.strip()[:200]
        req_row = await db.upsert_registration_request(
            google_email=email,
            google_name=google_name,
            display_name=display_name,
            note=note,
        )
        request.state.log_detail = f"register_request:{email}"
        await notify_event(
            "signup_request",
            "새 가족 가입 요청",
            f"{display_name} ({email})" + (f" — {note}" if note else ""),
        )
        return JSONResponse(
            status_code=status.HTTP_201_CREATED,
            content={
                "id": req_row["id"],
                "email": email,
                "displayName": req_row["displayName"],
                "note": req_row["note"],
                "status": "pending",
                "message": "가입 신청이 접수되었습니다. 관리자 승인 후 다시 Google 로그인해 주세요.",
            },
        )

    @app.get("/api/client-config")
    async def get_client_config(user_id: str = Depends(require_auth)) -> dict[str, Any]:
        eff = runtime_cfg.effective
        return {
            "userId": user_id,
            "nlApiKey": eff.nl_api_key,
        }

    @app.put("/api/family/shelf")
    async def sync_family_shelf(
        request: Request,
        body: FamilyShelfSyncRequest,
        user_id: str = Depends(require_auth),
    ) -> dict[str, Any]:
        normalized: list[str] = []
        seen: set[str] = set()
        for raw in body.isbns:
            isbn13 = normalize_isbn13(raw)
            if isbn13 and isbn13 not in seen:
                seen.add(isbn13)
                normalized.append(isbn13)
        count = await db.replace_family_shelf(user_id, normalized)
        request.state.log_detail = f"shelf:{count}"
        return {"userId": user_id, "count": count}

    @app.get("/api/family/shelf/isbn/{isbn}")
    async def lookup_family_owners(
        isbn: str,
        user_id: str = Depends(require_auth),
    ) -> dict[str, Any]:
        isbn13 = normalize_isbn13(isbn)
        if not isbn13:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid ISBN. Provide a 10- or 13-digit ISBN.",
            )
        owners = await db.find_family_owners_by_isbn(isbn13, exclude_user_id=user_id)
        return {"isbn13": isbn13, "owners": owners}

    @app.get("/api/books/isbn/{isbn}", dependencies=[Depends(require_auth)])
    async def get_book_by_isbn(request: Request, isbn: str) -> dict[str, Any]:
        isbn13 = normalize_isbn13(isbn)
        if not isbn13:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid ISBN. Provide a 10- or 13-digit ISBN.",
            )
        book, cache_hit = await state["lookup"].find_by_isbn(isbn13)
        request.state.log_detail = "cache hit" if cache_hit else "cache miss"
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

    @app.post("/api/books/recognize-cover")
    async def recognize_cover(
        request: Request,
        image: UploadFile = File(...),
        user_id: str = Depends(require_vision_rate_limit),
    ) -> dict[str, Any]:
        eff = runtime_cfg.effective
        raw = await image.read(eff.max_upload_bytes + 1)
        mime_type, _ = _validate_image_bytes(raw, eff.max_upload_bytes)
        t0 = time.monotonic()
        requested_vision_model = (
            eff.vision_model_priority[0] if eff.vision_model_priority else eff.litellm_vision_model
        )
        try:
            extracted, model_used = await state["litellm"].extract_book_query(raw, mime_type=mime_type)
            duration_ms = int((time.monotonic() - t0) * 1000)
            await db.insert_llm_usage(
                user_id=user_id,
                task_type="cover_vision",
                requested_model=requested_vision_model,
                actual_model=model_used,
                success=True,
                status_code=200,
                duration_ms=duration_ms,
            )
            request.state.log_detail = model_used
        except Exception as exc:
            duration_ms = int((time.monotonic() - t0) * 1000)
            code = _extract_http_code(exc)
            await db.insert_llm_usage(
                user_id=user_id,
                task_type="cover_vision",
                requested_model=requested_vision_model,
                actual_model=None,
                success=False,
                status_code=code,
                duration_ms=duration_ms,
                error_text=str(exc),
            )
            await notify_event("litellm_error", "LiteLLM 표지 인식 오류", f"사용자: {user_id}\n오류: {exc}")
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

    @app.post("/api/reports/monthly")
    async def generate_monthly_report(
        request: Request,
        body: MonthlyReportRequest,
        user_id: str = Depends(require_auth),
    ) -> dict[str, Any]:
        if not YEAR_MONTH_RE.match(body.yearMonth):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="yearMonth must be YYYY-MM.")

        # Compact canonical JSON to minimize LLM input tokens
        compact = {
            "ym": body.yearMonth,
            "pages": body.totalPages,
            "done": body.completedCount,
            "days": body.activeDays,
            "streak": body.streakDays,
            "cats": [c.strip()[:20] for c in body.topCategories if c.strip()][:5],
            "completed": [t.strip()[:40] for t in body.completedBooks if t.strip()][:15],
            "reading": [t.strip()[:40] for t in body.readingBooks if t.strip()][:10],
        }
        compact_json = json.dumps(compact, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
        input_hash = hashlib.sha256(compact_json.encode("utf-8")).hexdigest()

        if not body.forceRefresh:
            cached = await db.get_monthly_report(user_id, body.yearMonth, input_hash)
            if cached is not None:
                request.state.log_detail = "report cache hit"
                return {
                    "yearMonth": body.yearMonth,
                    "cached": True,
                    "modelUsed": cached["modelUsed"],
                    "generatedAt": cached["createdAt"],
                    **cached["report"],
                }

        # Limit uncached LLM report calls to 5 per hour per user
        rate_limiter.check(f"report:{user_id}", limit=5, window_seconds=3600.0)
        eff = runtime_cfg.effective
        requested_report_model = (
            eff.report_model_priority[0] if eff.report_model_priority else eff.litellm_report_model
        )
        t0 = time.monotonic()
        try:
            report, model_used = await state["litellm"].generate_monthly_report(compact_json)
            duration_ms = int((time.monotonic() - t0) * 1000)
            await db.insert_llm_usage(
                user_id=user_id,
                task_type="monthly_report",
                requested_model=requested_report_model,
                actual_model=model_used,
                success=True,
                status_code=200,
                duration_ms=duration_ms,
            )
            request.state.log_detail = model_used
        except Exception as exc:
            duration_ms = int((time.monotonic() - t0) * 1000)
            code = _extract_http_code(exc)
            await db.insert_llm_usage(
                user_id=user_id,
                task_type="monthly_report",
                requested_model=requested_report_model,
                actual_model=None,
                success=False,
                status_code=code,
                duration_ms=duration_ms,
                error_text=str(exc),
            )
            await notify_event("litellm_error", "LiteLLM 리포트 생성 오류", f"사용자: {user_id}\n오류: {exc}")
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"Monthly report generation failed: {exc}",
            ) from exc

        generated_at = await db.upsert_monthly_report(
            user_id=user_id,
            year_month=body.yearMonth,
            input_hash=input_hash,
            report=report,
            model_used=model_used,
        )
        return {
            "yearMonth": body.yearMonth,
            "cached": False,
            "modelUsed": model_used,
            "generatedAt": generated_at,
            **report,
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
        request.state.log_detail = f"{book_count}권 ({ext})"
        await notify_event(
            "backup_done",
            "백업 완료",
            f"사용자: {user_id} · 도서 {book_count}권 · {len(raw)} bytes ({filename})",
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
