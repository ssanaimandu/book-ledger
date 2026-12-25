from __future__ import annotations

import re
import sqlite3
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Cookie, Depends, HTTPException, Request, Response, status
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from app.auth import (
    ADMIN_COOKIE_NAME,
    ADMIN_SESSION_TTL_SECONDS,
    AdminSessionManager,
    SlidingWindowRateLimiter,
    generate_user_token,
    hash_token,
)
from app.config import USER_ID_RE, Settings
from app.db import Database
from app.services.runtime_config import ALLOWED_RUNTIME_KEYS, SECRET_KEYS, RuntimeConfigProvider

STATIC_HTML = Path(__file__).parent / "static" / "admin.html"


class LoginRequest(BaseModel):
    password: str = Field(..., min_length=1, max_length=256)


class CreateUserRequest(BaseModel):
    userId: str = Field(..., min_length=1, max_length=32)
    displayName: str = Field(..., min_length=1, max_length=60)


class PatchUserRequest(BaseModel):
    isActive: bool


def build_admin_router(
    *,
    cfg: Settings,
    db: Database,
    runtime_cfg: RuntimeConfigProvider,
    session_manager: AdminSessionManager,
    rate_limiter: SlidingWindowRateLimiter,
    state: dict[str, Any],
) -> APIRouter:
    router = APIRouter()
    env_users = cfg.resolved_user_tokens()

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
        client_ip = request.client.host if request.client else "unknown"
        rate_limiter.check(f"admin_login:{client_ip}", limit=5)

        if not session_manager.verify_password(body.password):
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="관리자 암호가 올바르지 않습니다.",
            )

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
            **stats,
        }

    @router.get("/admin/api/users", dependencies=[Depends(require_admin)])
    async def admin_list_users() -> dict[str, Any]:
        env_list = [
            {
                "userId": uid,
                "displayName": "기본 관리자(.env)" if uid == "default" else f"{uid} (.env)",
                "tokenPrefix": f"{tok[:6]}..." if len(tok) > 6 else "****",
                "token": tok,
                "isActive": True,
                "createdAt": None,
                "lastUsedAt": None,
                "source": "env",
            }
            for uid, tok in env_users.items()
        ]
        db_list = await db.list_users()
        return {"users": env_list + db_list}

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
        token = generate_user_token()
        try:
            user = await db.create_user(
                user_id=user_id,
                display_name=display_name,
                token_hash=hash_token(token),
                token_prefix=f"{token[:7]}...",
                token_plain=token,
            )
        except sqlite3.IntegrityError as exc:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"'{user_id}' 사용자가 이미 존재합니다.",
            ) from exc
        return {"user": user, "token": token}

    @router.patch("/admin/api/users/{user_id}", dependencies=[Depends(require_admin)])
    async def admin_patch_user(user_id: str, body: PatchUserRequest) -> dict[str, Any]:
        if user_id in env_users:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=".env 계정은 웹 UI에서 변경할 수 없습니다.",
            )
        updated = await db.update_user_active(user_id, body.isActive)
        if not updated:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="사용자를 찾을 수 없습니다.")
        return {"ok": True, "userId": user_id, "isActive": body.isActive}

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

    @router.get("/admin/api/settings", dependencies=[Depends(require_admin)])
    async def admin_get_settings() -> dict[str, Any]:
        return {
            "settings": runtime_cfg.to_admin_view(),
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
                    # Blank secret input preserves current value
                    continue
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
            elif key == "litellm_vision_model":
                model = str(raw_val or "").strip()
                if not re.match(r"^[a-zA-Z0-9._:/-]{1,120}$", model):
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="올바른 모델 별칭 형식이 아닙니다.",
                    )
                to_save[key] = model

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

    @router.delete("/admin/api/cache/isbn", dependencies=[Depends(require_admin)])
    async def admin_clear_isbn_cache() -> dict[str, Any]:
        removed = await db.clear_isbn_cache()
        return {"ok": True, "removed": removed}

    return router
