"""安全组件：JWT 签发 / 校验、口令哈希、敏感字段对称加密、鉴权依赖。

全部使用成熟安全库（PyJWT / passlib-bcrypt / cryptography-Fernet），
不手写密码学（P0 规则 8）。
"""

import logging
import uuid
from datetime import datetime, timedelta, timezone
from typing import Optional

import bcrypt
import jwt
from cryptography.fernet import Fernet, InvalidToken
from fastapi import Depends
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.core.config import Settings, get_settings
from app.core.exceptions import TokenExpiredError

logger = logging.getLogger(__name__)

_bearer_scheme = HTTPBearer(auto_error=False)

# bcrypt 仅处理前 72 字节，超长口令需先截断（成熟安全库，不手写密码学，P0 规则 8）
_BCRYPT_MAX_BYTES = 72


# ---------------- 口令哈希 ----------------
def hash_password(password: str) -> str:
    """生成口令哈希（bcrypt）。"""
    secret = password.encode("utf-8")[:_BCRYPT_MAX_BYTES]
    return bcrypt.hashpw(secret, bcrypt.gensalt()).decode("utf-8")


def verify_password(plain: str, hashed: str) -> bool:
    """校验口令与哈希是否匹配（异常时返回 False，不抛出）。"""
    try:
        secret = plain.encode("utf-8")[:_BCRYPT_MAX_BYTES]
        return bcrypt.checkpw(secret, hashed.encode("utf-8"))
    except (ValueError, TypeError):
        return False


# ---------------- JWT ----------------
def create_access_token(user_id: uuid.UUID, settings: Settings) -> str:
    """签发访问令牌，subject 为 user_id。"""
    now = datetime.now(timezone.utc)
    payload = {
        "sub": str(user_id),
        "iat": now,
        "exp": now + timedelta(minutes=settings.JWT_EXPIRE_MINUTES),
    }
    return jwt.encode(payload, settings.JWT_SECRET, algorithm=settings.JWT_ALGORITHM)


def decode_access_token(token: str, settings: Settings) -> uuid.UUID:
    """校验并解析令牌，返回 user_id；无效 / 过期统一抛 TokenExpiredError。"""
    try:
        payload = jwt.decode(
            token, settings.JWT_SECRET, algorithms=[settings.JWT_ALGORITHM]
        )
    except jwt.PyJWTError as exc:
        raise TokenExpiredError() from exc
    sub = payload.get("sub")
    if not sub:
        raise TokenExpiredError()
    try:
        return uuid.UUID(sub)
    except (ValueError, TypeError) as exc:
        raise TokenExpiredError() from exc


# ---------------- 敏感字段对称加密 ----------------
def _fernet(settings: Settings) -> Fernet:
    if not settings.FIELD_ENC_KEY:
        raise RuntimeError("FIELD_ENC_KEY 未配置，无法加解密敏感字段")
    return Fernet(settings.FIELD_ENC_KEY.encode())


def encrypt_field(plain: Optional[str], settings: Settings) -> Optional[str]:
    """加密敏感字段（真实姓名 / 手机号）。"""
    if plain is None:
        return None
    return _fernet(settings).encrypt(plain.encode("utf-8")).decode("utf-8")


def decrypt_field(token: Optional[str], settings: Settings) -> Optional[str]:
    """解密敏感字段；密文损坏或密钥不匹配时返回 None 并记录告警（不抛栈）。"""
    if token is None:
        return None
    try:
        return _fernet(settings).decrypt(token.encode("utf-8")).decode("utf-8")
    except InvalidToken:
        logger.warning("字段解密失败：密文损坏或密钥不匹配")
        return None


# ---------------- 鉴权依赖 ----------------
def _audit_token_rejected() -> None:
    """401 审计（best-effort、脱敏；写入失败仅告警，不影响主流程）。"""
    try:
        from app.services import rds

        session = rds.get_session_factory()()
        try:
            rds.create_audit_log(
                session, None, "token_rejected", "token invalid or expired"
            )
        finally:
            session.close()
    except (OSError, RuntimeError) as exc:
        logger.warning("token_rejected 审计写入失败：%s", type(exc).__name__)


def get_current_user_id(
    credentials: Optional[HTTPAuthorizationCredentials] = Depends(_bearer_scheme),
    settings: Settings = Depends(get_settings),
) -> uuid.UUID:
    """从 Authorization: Bearer <JWT> 解析并注入 user_id（P0 规则 8）。"""
    if credentials is None or not credentials.credentials:
        _audit_token_rejected()
        raise TokenExpiredError()
    try:
        return decode_access_token(credentials.credentials, settings)
    except TokenExpiredError:
        _audit_token_rejected()
        raise