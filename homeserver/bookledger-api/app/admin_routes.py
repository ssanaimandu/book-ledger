from __future__ import annotations

import io
import re
import sqlite3
from pathlib import Path
from typing import Any, Awaitable, Callable
from urllib.parse import urlencode

import qrcode
import qrcode.image.svg
from fastapi import APIRouter, Cookie, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from app.auth import (
    ADMIN_COOKIE_NAME,
    ADMIN_SESSION_TTL_SECONDS,
    AdminSessionManager,
    SlidingWindowRateLimiter,
    generate_user_token,
    hash_admin_password,
    hash_token,
)
from app.config import USER_ID_RE, Settings
from app.db import Database, DatabaseIntegrityError
from app.services.google_auth import normalize_google_email
from app.services.runtime_config import ALLOWED_RUNTIME_KEYS, SECRET_KEYS, RuntimeConfigProvider
from app.services.webhook import send_webhook, validate_webhook_url

STATIC_HTML = Path(__file__).parent / "static" / "admin.html"
BACKUP_FILENAME_RE = re.compile(r"^bookledger_backup_[0-9_]+\.(json|blbak)$")


class LoginRequest(BaseModel):
    password: str = Field(..., min_length=1, max_length=256)


class CreateUserRequest(BaseModel):
    userId: str = Field(..., min_length=1, max_length=32)
    displayName: str = Field(..., min_length=1, max_length=60)
    googleEmail: str | None = Field(default=None, max_length=120)


class PatchUserRequest(BaseModel):
    isActive: bool | None = None
    googleEmail: str | None = Field(default=None, max_length=120)
    clearGoogleEmail: bool = False


class ApproveRegistrationRequest(BaseModel):
    userId: str = Field(..., min_length=1, max_length=32)
    displayName: str | None = Field(default=None, max_length=60)


class ChangePasswordRequest(BaseModel):
    currentPassword: str = Field(..., min_length=1, max_length=256)
    newPassword: str = Field(..., min_length=8, max_length=256)


class WebhookTestRequest(BaseModel):
    url: str | None = None


def build_admin_router(
    *,
    cfg: Settings,
    db: Database,
    runtime_cfg: RuntimeConfigProvider,
    session_manager: AdminSessionManager,
    rate_limiter: SlidingWindowRateLimiter,
    state: dict[str, Any],
    notify_event: Callable[[str, str, str], Awaitable[None]] | None = None,
) -> APIRouter:
    router = APIRouter()
    env_users = cfg.resolved_user_tokens()

    def _set_admin_cookie(request: Request, response: Response) -> None:
        token = session_manager.issue_token()
        is_https = request.url.scheme == "https" or request.headers.get("x-forwarded-proto") == "https"
        response.set_cookie(
            key=ADMIN_COOKIE_NAME,
            value=token,
            max_age=ADMIN_SESSION_TTL_SECONDS,
            httponly=True,
            samesite="strict",
            secure=is_https,
            path="/",
        )

    def require_admin(
        bl_admin_session: str | None = Cookie(default=None, alias=ADMIN_COOKIE_NAME),
    ) -> None:
        if not session_manager.is_configured:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="관리자 암호(BOOKLEDGER_ADMIN_PASSWORD)가 설정되지 않았습니다.",
            )
        if not session_manager.verify_token(bl_admin_session):
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="관리자 로그인이 필요합니다.",
            )

    @router.get("/admin", include_in_schema=False)
    async def admin_page() -> FileResponse:
        return FileResponse(STATIC_HTML, media_type="text/html; charset=utf-8")

    @router.post("/admin/api/login")
    async def admin_login(body: LoginRequest, request: Request, response: Response) -> dict[str, Any]:
        if not session_manager.is_configured:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="관리자 암호(BOOKLEDGER_ADMIN_PASSWORD)가 설정되지 않았습니다.",
            )
        peer = request.client.host if request.client else ""
        xff = request.headers.get("x-forwarded-for", "").strip() if peer in ("127.0.0.1", "::1", "") else ""
        client_ip = xff.split(",")[0].strip() if xff else (peer or "unknown")
        try:
            rate_limiter.check(f"admin_login:{client_ip}", limit=5)
        except HTTPException:
            if notify_event is not None:
                await notify_event("login_fail", "관리자 로그인 반복 실패", f"IP: {client_ip} (분당 5회 초과 차단)")
            raise

        if not session_manager.verify_password(body.password):
            if notify_event is not None:
                await notify_event("login_fail", "관리자 로그인 실패", f"IP: {client_ip}")
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="관리자 암호가 올바르지 않습니다.",
            )

        _set_admin_cookie(request, response)
        return {"ok": True}

    @router.post("/admin/api/logout")
    async def admin_logout(response: Response) -> dict[str, Any]:
        response.delete_cookie(key=ADMIN_COOKIE_NAME, path="/")
        return {"ok": True}

    @router.get("/admin/api/overview", dependencies=[Depends(require_admin)])
    async def admin_overview() -> dict[str, Any]:
        litellm_status = await state["litellm"].check_health()
        stats = await db.get_overview_stats()
        db_users = await db.list_users()
        eff = runtime_cfg.effective
        return {
            "version": cfg.app_version,
            "litellm": litellm_status,
            "nlApiConfigured": bool(eff.nl_api_key),
            "envUserCount": len(env_users),
            "dbUserCount": len(db_users),
            "activeDbUserCount": sum(1 for u in db_users if u["isActive"]),
            "pendingRegistrationCount": await db.count_pending_registration_requests(),
            **stats,
        }

    # --- S1: Users & Onboarding QR ---

    @router.get("/admin/api/users", dependencies=[Depends(require_admin)])
    async def admin_list_users() -> dict[str, Any]:
        default_google_email = runtime_cfg.effective.default_user_google_email or None
        env_list = [
            {
                "userId": uid,
                "displayName": "기본 관리자(.env)" if uid == "default" else f"{uid} (.env)",
                "tokenPrefix": f"{tok[:6]}..." if len(tok) > 6 else "****",
                "token": tok,
                "googleEmail": default_google_email if uid == "default" else None,
                "isActive": True,
                "createdAt": None,
                "lastUsedAt": None,
                "source": "env",
            }
            for uid, tok in env_users.items()
        ]
        db_list = await db.list_users()
        return {"users": env_list + db_list}

    @router.get("/admin/api/users/{user_id}/qr.svg", dependencies=[Depends(require_admin)])
    async def admin_user_qr(user_id: str, request: Request) -> Response:
        token: str | None = env_users.get(user_id)
        if token is None:
            for u in await db.list_users():
                if u["userId"] == user_id:
                    candidate = u.get("token")
                    if candidate and not candidate.endswith("..."):
                        token = candidate
                    break
        if not token:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="전체 토큰이 저장된 사용자를 찾을 수 없습니다. 재발급 후 다시 시도해 주세요.",
            )
        forwarded_proto = request.headers.get("x-forwarded-proto") or request.url.scheme
        host = request.headers.get("x-forwarded-host") or request.headers.get("host") or request.url.netloc
        base_url = f"{forwarded_proto}://{host}"
        payload = "bookledger://setup?" + urlencode({"url": base_url, "token": token, "user": user_id})

        img = qrcode.make(payload, image_factory=qrcode.image.svg.SvgPathImage, box_size=8, border=2)
        buf = io.BytesIO()
        img.save(buf)
        return Response(content=buf.getvalue(), media_type="image/svg+xml")

    @router.post(
        "/admin/api/users",
        status_code=status.HTTP_201_CREATED,
        dependencies=[Depends(require_admin)],
    )
    async def admin_create_user(body: CreateUserRequest) -> dict[str, Any]:
        user_id = body.userId.strip()
        display_name = body.displayName.strip()
        if not USER_ID_RE.match(user_id):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="사용자 ID는 영문·숫자·밑줄·하이픈(1~32자)만 사용할 수 있습니다.",
            )
        if user_id in env_users:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{user_id}'는 .env에 이미 정의된 사용자입니다.",
            )
        try:
            google_email = normalize_google_email(body.googleEmail)
        except ValueError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        if google_email:
            if google_email == runtime_cfg.effective.default_user_google_email:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"'{google_email}'는 이미 기본 관리자 계정에 연결되어 있습니다.",
                )
            existing = await db.get_user_by_google_email(google_email)
            if existing is not None:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"'{google_email}'는 이미 '{existing['userId']}' 계정에 연결되어 있습니다.",
                )

        token = generate_user_token()
        try:
            user = await db.create_user(
                user_id=user_id,
                display_name=display_name,
                token_hash=hash_token(token),
                token_prefix=f"{token[:7]}...",
                token_plain=token,
                google_email=google_email,
            )
        except (sqlite3.IntegrityError, DatabaseIntegrityError) as exc:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{user_id}' 사용자가 이미 존재합니다.",
            ) from exc
        return {"user": user, "token": token}

    @router.patch("/admin/api/users/{user_id}", dependencies=[Depends(require_admin)])
    async def admin_patch_user(user_id: str, body: PatchUserRequest) -> dict[str, Any]:
        wants_email_update = body.clearGoogleEmail or body.googleEmail is not None
        new_email: str | None = None
        if wants_email_update:
            if body.clearGoogleEmail:
                new_email = None
            else:
                try:
                    new_email = normalize_google_email(body.googleEmail)
                except ValueError as exc:
                    raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        if user_id in env_users:
            if body.isActive is not None:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail=".env 계정의 활성 상태는 웹 UI에서 변경할 수 없습니다.",
                )
            if user_id == "default" and wants_email_update:
                if new_email:
                    existing = await db.get_user_by_google_email(new_email)
                    if existing is not None:
                        raise HTTPException(
                            status_code=status.HTTP_409_CONFLICT,
                            detail=f"'{new_email}'는 이미 '{existing['userId']}' 계정에 연결되어 있습니다.",
                        )
                    await db.set_runtime_settings({"default_user_google_email": new_email})
                else:
                    await db.delete_runtime_setting("default_user_google_email")
                await runtime_cfg.reload()
                return {"ok": True, "userId": user_id, "googleEmail": new_email}
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=".env 계정은 웹 UI에서 변경할 수 없습니다.",
            )

        updated_any = False
        if wants_email_update:
            if new_email:
                if new_email == runtime_cfg.effective.default_user_google_email:
                    raise HTTPException(
                        status_code=status.HTTP_409_CONFLICT,
                        detail=f"'{new_email}'는 이미 기본 관리자 계정에 연결되어 있습니다.",
                    )
                existing = await db.get_user_by_google_email(new_email)
                if existing is not None and existing["userId"] != user_id:
                    raise HTTPException(
                        status_code=status.HTTP_409_CONFLICT,
                        detail=f"'{new_email}'는 이미 '{existing['userId']}' 계정에 연결되어 있습니다.",
                    )
            updated_any = await db.update_user_google_email(user_id, new_email) or updated_any

        if body.isActive is not None:
            updated_any = await db.update_user_active(user_id, body.isActive) or updated_any

        if not updated_any:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="사용자를 찾을 수 없습니다.")
        return {
            "ok": True,
            "userId": user_id,
            **({"isActive": body.isActive} if body.isActive is not None else {}),
            **({"googleEmail": new_email} if wants_email_update else {}),
        }

    @router.post("/admin/api/users/{user_id}/rotate", dependencies=[Depends(require_admin)])
    async def admin_rotate_user_token(user_id: str) -> dict[str, Any]:
        if user_id in env_users:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=".env 계정 토큰은 웹 UI에서 재발급할 수 없습니다.",
            )
        new_token = generate_user_token()
        prefix = f"{new_token[:7]}..."
        updated = await db.rotate_user_token(user_id, hash_token(new_token), prefix, new_token)
        if not updated:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="사용자를 찾을 수 없습니다.")
        return {"ok": True, "userId": user_id, "tokenPrefix": prefix, "token": new_token}

    @router.delete("/admin/api/users/{user_id}", dependencies=[Depends(require_admin)])
    async def admin_delete_user(user_id: str) -> dict[str, Any]:
        if user_id in env_users:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=".env 계정은 웹 UI에서 삭제할 수 없습니다.",
            )
        deleted = await db.delete_user(user_id)
        if not deleted:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="사용자를 찾을 수 없습니다.")
        return {"ok": True, "userId": user_id}

    # --- Registration Requests (Google Signup Approval) ---

    @router.get("/admin/api/registration-requests", dependencies=[Depends(require_admin)])
    async def admin_list_registration_requests() -> dict[str, Any]:
        return {"requests": await db.list_registration_requests()}

    @router.post("/admin/api/registration-requests/{request_id}/approve", dependencies=[Depends(require_admin)])
    async def admin_approve_registration_request(
        request_id: int,
        body: ApproveRegistrationRequest,
    ) -> dict[str, Any]:
        req_row = await db.get_registration_request_by_id(request_id)
        if req_row is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="가입 요청을 찾을 수 없습니다.")
        if req_row["status"] == "approved":
            raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="이미 승인된 요청입니다.")

        user_id = body.userId.strip()
        if not USER_ID_RE.match(user_id):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="사용자 ID는 영문·숫자·밑줄·하이픈(1~32자)만 사용할 수 있습니다.",
            )
        if user_id in env_users:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{user_id}'는 .env에 이미 정의된 사용자입니다.",
            )

        google_email = str(req_row["googleEmail"]).strip().lower()
        if google_email == runtime_cfg.effective.default_user_google_email:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{google_email}'는 이미 기본 관리자 계정에 연결되어 있습니다.",
            )
        existing = await db.get_user_by_google_email(google_email)
        if existing is not None:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{google_email}'는 이미 '{existing['userId']}' 계정에 연결되어 있습니다.",
            )

        display_name = (body.displayName or "").strip() or req_row["displayName"] or user_id
        token = generate_user_token()
        try:
            user = await db.create_user(
                user_id=user_id,
                display_name=display_name,
                token_hash=hash_token(token),
                token_prefix=f"{token[:7]}...",
                token_plain=token,
                google_email=google_email,
            )
        except (sqlite3.IntegrityError, DatabaseIntegrityError) as exc:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{user_id}' 사용자가 이미 존재합니다.",
            ) from exc

        await db.mark_registration_request(request_id, "approved", assigned_user_id=user_id)
        return {"ok": True, "requestId": request_id, "user": user, "token": token}

    @router.post("/admin/api/registration-requests/{request_id}/reject", dependencies=[Depends(require_admin)])
    async def admin_reject_registration_request(request_id: int) -> dict[str, Any]:
        req_row = await db.get_registration_request_by_id(request_id)
        if req_row is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="가입 요청을 찾을 수 없습니다.")
        if req_row["status"] == "approved":
            raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="이미 승인된 요청은 거절할 수 없습니다.")
        await db.mark_registration_request(request_id, "rejected", assigned_user_id=None)
        return {"ok": True, "requestId": request_id}

    @router.delete("/admin/api/registration-requests/{request_id}", dependencies=[Depends(require_admin)])
    async def admin_delete_registration_request(request_id: int) -> dict[str, Any]:
        deleted = await db.delete_registration_request(request_id)
        if not deleted:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="가입 요청을 찾을 수 없습니다.")
        return {"ok": True, "requestId": request_id}

    # --- S2: Backup Snapshot Browser ---

    @router.get("/admin/api/backups", dependencies=[Depends(require_admin)])
    async def admin_list_backups(userId: str | None = Query(default=None)) -> dict[str, Any]:
        clean_uid = (userId or "").strip() or None
        if clean_uid and not USER_ID_RE.match(clean_uid):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="잘못된 userId입니다.")
        return {"snapshots": await db.list_all_backup_snapshots(clean_uid)}

    @router.get("/admin/api/backups/{user_id}/{filename}/download", dependencies=[Depends(require_admin)])
    async def admin_download_backup(user_id: str, filename: str) -> FileResponse:
        if not USER_ID_RE.match(user_id) or not BACKUP_FILENAME_RE.match(filename):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="잘못된 요청 파라미터입니다.")
        meta = await db.get_backup_snapshot_by_name(user_id, filename)
        if meta is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="백업 파일을 찾을 수 없습니다.")
        path = db.resolve_backup_path(user_id, filename)
        if not path.exists():
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="디스크에서 백업 파일을 찾을 수 없습니다.")
        media_type = "application/octet-stream" if filename.endswith(".blbak") else "application/json"
        return FileResponse(path, media_type=media_type, filename=filename)

    @router.delete("/admin/api/backups/{user_id}/{filename}", dependencies=[Depends(require_admin)])
    async def admin_delete_backup(user_id: str, filename: str) -> dict[str, Any]:
        if not USER_ID_RE.match(user_id) or not BACKUP_FILENAME_RE.match(filename):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="잘못된 요청 파라미터입니다.")
        deleted = await db.delete_backup_snapshot(user_id, filename)
        if not deleted:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="백업 파일을 찾을 수 없습니다.")
        return {"ok": True, "userId": user_id, "filename": filename}

    # --- S3: API Call Logs ---

    @router.get("/admin/api/logs", dependencies=[Depends(require_admin)])
    async def admin_logs(
        limit: int = Query(default=100, ge=1, le=300),
        errorsOnly: bool = Query(default=False),
        pathPrefix: str | None = Query(default=None),
    ) -> dict[str, Any]:
        prefix = (pathPrefix or "").strip() or None
        return {"logs": await db.list_api_logs(limit=limit, errors_only=errorsOnly, path_prefix=prefix)}

    # --- S4: LLM Usage Stats ---

    @router.get("/admin/api/llm-stats", dependencies=[Depends(require_admin)])
    async def admin_llm_stats(days: int = Query(default=7, ge=1, le=90)) -> dict[str, Any]:
        return await db.get_llm_usage_stats(days=days)

    # --- S8: Runtime Settings, Admin Password Change & Webhook Test ---

    @router.get("/admin/api/settings", dependencies=[Depends(require_admin)])
    async def admin_get_settings() -> dict[str, Any]:
        default_aliases = [
            "gemini-flash",
            "gemini-flash-lite",
            "gemma-vision",
            "openrouter-free-vision",
            "book-cover-vision",
            "book-report-text",
        ]
        live_models: list[str] = []
        list_fn = getattr(state["litellm"], "list_models", None)
        if list_fn is not None:
            live_models = await list_fn()
        available_models = sorted(set(default_aliases + live_models))
        return {
            "settings": runtime_cfg.to_admin_view(),
            "availableModels": available_models,
            "passwordOverridden": bool(runtime_cfg.effective.admin_password_hash),
            "resetAdminPasswordActive": cfg.reset_admin_password,
            "envOnlyNotice": "GEMINI_API_KEY, OPENROUTER_API_KEY, TS_AUTHKEY, LITELLM_MASTER_KEY는 보안을 위해 홈서버 .env에서만 관리합니다.",
        }

    @router.put("/admin/api/settings", dependencies=[Depends(require_admin)])
    async def admin_update_settings(request: Request) -> dict[str, Any]:
        payload = await request.json()
        if not isinstance(payload, dict):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="JSON 객체가 필요합니다.")

        to_save: dict[str, str] = {}
        int_bounds = {
            "max_backup_snapshots": (1, 365),
            "max_backup_bytes": (1024, 200 * 1024 * 1024),
            "max_upload_bytes": (1024, 50 * 1024 * 1024),
            "rate_limit_per_min": (1, 10000),
            "vision_rate_limit_per_min": (1, 1000),
        }

        for key, raw_val in payload.items():
            if key not in ALLOWED_RUNTIME_KEYS:
                continue
            if key in SECRET_KEYS:
                if raw_val is None:
                    continue
                text = str(raw_val).strip()
                if text == "":
                    continue
                if key == "webhook_url":
                    ok_url, url_err = validate_webhook_url(text, resolve_dns=False)
                    if not ok_url:
                        raise HTTPException(
                            status_code=status.HTTP_400_BAD_REQUEST,
                            detail=url_err,
                        )
                to_save[key] = text
            elif key in int_bounds:
                lo, hi = int_bounds[key]
                try:
                    num = int(raw_val)
                except (TypeError, ValueError) as exc:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"'{key}' 값은 정수여야 합니다.",
                    ) from exc
                if not (lo <= num <= hi):
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"'{key}' 값은 {lo}~{hi} 범위여야 합니다.",
                    )
                to_save[key] = str(num)
            elif key in ("litellm_vision_model", "litellm_report_model"):
                model = str(raw_val or "").strip()
                if not re.match(r"^[a-zA-Z0-9._:/-]{1,120}$", model):
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="올바른 모델 별칭 형식이 아닙니다.",
                    )
                to_save[key] = model
            elif key == "google_oauth_client_id":
                cid = str(raw_val or "").strip()
                if cid and not re.match(r"^[a-zA-Z0-9._-]{10,200}$", cid):
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="올바른 Google OAuth 클라이언트 ID 형식이 아닙니다.",
                    )
                to_save[key] = cid
            elif key in ("vision_model_priority", "report_model_priority"):
                raw_items = (
                    raw_val
                    if isinstance(raw_val, list)
                    else str(raw_val or "").replace("\n", ",").split(",")
                )
                cleaned: list[str] = []
                seen: set[str] = set()
                for item in raw_items:
                    model = str(item or "").strip()
                    if not model:
                        continue
                    if not re.match(r"^[a-zA-Z0-9._:/-]{1,120}$", model):
                        raise HTTPException(
                            status_code=status.HTTP_400_BAD_REQUEST,
                            detail=f"올바른 모델 별칭 형식이 아닙니다: {model}",
                        )
                    if model not in seen:
                        seen.add(model)
                        cleaned.append(model)
                if not cleaned:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="최소 1개 이상의 모델을 지정해야 합니다.",
                    )
                to_save[key] = ",".join(cleaned)
            elif key == "webhook_events":
                allowed = {"login_fail", "litellm_error", "backup_done", "signup_request"}
                raw_events = [e.strip() for e in str(raw_val or "").split(",") if e.strip()]
                to_save[key] = ",".join(sorted(e for e in raw_events if e in allowed))

        if to_save:
            await db.set_runtime_settings(to_save)
            await runtime_cfg.reload()
        return {"ok": True, "updatedKeys": sorted(to_save.keys()), "settings": runtime_cfg.to_admin_view()}

    @router.delete("/admin/api/settings/{key}", dependencies=[Depends(require_admin)])
    async def admin_reset_setting(key: str) -> dict[str, Any]:
        if key not in ALLOWED_RUNTIME_KEYS:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="지원하지 않는 설정 키입니다.")
        await db.delete_runtime_setting(key)
        await runtime_cfg.reload()
        return {"ok": True, "settings": runtime_cfg.to_admin_view()}

    @router.post("/admin/api/password", dependencies=[Depends(require_admin)])
    async def admin_change_password(
        body: ChangePasswordRequest, request: Request, response: Response
    ) -> dict[str, Any]:
        if not session_manager.verify_password(body.currentPassword):
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="현재 관리자 암호가 올바르지 않습니다.",
            )
        new_hash = hash_admin_password(body.newPassword)
        await db.set_runtime_settings({"admin_password_hash": new_hash})
        await runtime_cfg.reload()
        _set_admin_cookie(request, response)
        return {"ok": True}

    @router.post("/admin/api/webhook/test", dependencies=[Depends(require_admin)])
    async def admin_test_webhook(body: WebhookTestRequest) -> dict[str, Any]:
        target_url = (body.url or "").strip() or runtime_cfg.effective.webhook_url
        ok, msg = await send_webhook(
            state["http"],
            target_url,
            "웹훅 테스트 알림",
            "BookLedger 홈서버 알림 연동이 정상적으로 동작합니다.",
        )
        if not ok:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=msg)
        return {"ok": True, "message": msg}

    @router.delete("/admin/api/cache/isbn", dependencies=[Depends(require_admin)])
    async def admin_clear_isbn_cache() -> dict[str, Any]:
        removed = await db.clear_isbn_cache()
        return {"ok": True, "removed": removed}

    return router
