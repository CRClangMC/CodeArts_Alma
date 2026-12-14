"""认证服务：凭据校验 → 签发 JWT → 写脱敏审计（spec 5.5）。"""

import logging
import uuid
from typing import Optional

from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.exceptions import AppError, AuthInvalidError
from app.core.security import create_access_token, verify_password
from app.models import User
from app.schemas.auth import MeResponse, TokenData
from app.services import rds

logger = logging.getLogger(__name__)


def login(
    db: Session,
    username: str,
    password: str,
    settings: Settings,
    client_type: Optional[str] = None,
) -> TokenData:
    """校验用户名 / 口令并签发令牌；失败写脱敏审计且不暴露技术细节。"""
    user = rds.get_user_by_username(db, username)
    if user is None or not verify_password(password, user.password_hash):
        masked = f"username={username[:1]}***" if username else "username=***"
        rds.create_audit_log(db, None, "login_failed", detail_masked=masked)
        raise AuthInvalidError()
    role = user.role or "elder"
    if client_type == "family" and role != "family":
        logger.warning(
            "auth.login 拒绝 role=%s client_type=%s", role, client_type
        )
        raise AppError("ROLE_NOT_ALLOWED", "这个账号是老人账号，请用老人端登录", 403)
    token = create_access_token(user.user_id, settings)
    rds.create_audit_log(db, user.user_id, "login_success", detail_masked="login ok")
    logger.info(
        "auth.login 成功 user_id=%s client_type=%s role=%s",
        str(user.user_id),
        client_type or "unspecified",
        role,
    )
    return TokenData(
        access_token=token,
        token_type="bearer",
        expires_in=settings.JWT_EXPIRE_MINUTES * 60,
        role=role,
    )


def get_me(db: Session, user_id: uuid.UUID) -> MeResponse:
    """返回使用者基础信息（不含姓名/手机号明文），供客户端启动自动登录校验。"""
    user = db.get(User, user_id)
    if user is None:
        raise AuthInvalidError()
    profile = rds.get_user_profile(db, user_id)
    return MeResponse(
        user_id=user.user_id,
        username=user.username,
        preferred_name=profile.preferred_name if profile else None,
        role=user.role or "elder",
    )