"""认证服务：凭据校验 → 签发 JWT → 写脱敏审计（spec 5.5）。"""

import logging

from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.exceptions import AuthInvalidError
from app.core.security import create_access_token, verify_password
from app.schemas.auth import TokenData
from app.services import rds

logger = logging.getLogger(__name__)


def login(db: Session, username: str, password: str, settings: Settings) -> TokenData:
    """校验用户名 / 口令并签发令牌；失败写脱敏审计且不暴露技术细节。"""
    user = rds.get_user_by_username(db, username)
    if user is None or not verify_password(password, user.password_hash):
        masked = f"username={username[:1]}***" if username else "username=***"
        rds.create_audit_log(db, None, "login_failed", detail_masked=masked)
        raise AuthInvalidError()
    token = create_access_token(user.user_id, settings)
    rds.create_audit_log(db, user.user_id, "login_success", detail_masked="login ok")
    logger.info("auth.login 成功 user_id=%s", str(user.user_id))
    return TokenData(
        access_token=token,
        token_type="bearer",
        expires_in=settings.JWT_EXPIRE_MINUTES * 60,
    )