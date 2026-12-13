"""RDS 语义化数据访问层：get_db 依赖与全部语义化查询函数。

统一 SQLAlchemy 参数绑定，禁止字符串拼接 SQL；所有查询强制 user_id 过滤（P0 规则 8）。
engine / session 懒加载，避免导入即连接（便于测试注入）。
"""

import logging
import uuid
from typing import Optional

from sqlalchemy import create_engine, select
from sqlalchemy.orm import Session, sessionmaker

from app.core.config import get_settings
from app.models import (
    AuditLog,
    ConversationSummary,
    ShouchangNotification,
    SignalType,
    User,
    UserProfile,
)

logger = logging.getLogger(__name__)

_engine = None
_session_factory = None


def get_engine():
    """返回全局 Engine（懒加载）。"""
    global _engine
    if _engine is None:
        _engine = create_engine(
            get_settings().database_url, pool_pre_ping=True, future=True
        )
    return _engine


def get_session_factory() -> sessionmaker:
    """返回全局 Session 工厂（懒加载）。"""
    global _session_factory
    if _session_factory is None:
        _session_factory = sessionmaker(
            bind=get_engine(), autoflush=False, autocommit=False, future=True
        )
    return _session_factory


def get_db():
    """FastAPI 依赖：产出请求级 Session，请求结束自动关闭。"""
    session = get_session_factory()()
    try:
        yield session
    finally:
        session.close()


# ---------------- 用户与鉴权 ----------------
def get_user_by_username(db: Session, username: str) -> Optional[User]:
    stmt = select(User).where(User.username == username)
    return db.execute(stmt).scalar_one_or_none()


def create_user(
    db: Session,
    username: str,
    password_hash: str,
    real_name_enc: Optional[str] = None,
    phone_enc: Optional[str] = None,
) -> User:
    """创建用户并同步初始化空画像（design 2.3.2 生命周期策略）。"""
    user = User(
        username=username,
        password_hash=password_hash,
        real_name_enc=real_name_enc,
        phone_enc=phone_enc,
    )
    db.add(user)
    db.flush()
    db.add(UserProfile(user_id=user.user_id, recent_topics=[]))
    db.commit()
    db.refresh(user)
    return user


# ---------------- 画像与记忆 ----------------
def get_user_profile(db: Session, user_id: uuid.UUID) -> Optional[UserProfile]:
    return db.get(UserProfile, user_id)


def query_user_memory(
    db: Session, user_id: uuid.UUID, summary_limit: int = 5
):
    """读取用户画像与最近若干条摘要（强制 user_id 过滤，行级隔离）。"""
    profile = db.get(UserProfile, user_id)
    stmt = (
        select(ConversationSummary)
        .where(ConversationSummary.user_id == user_id)
        .order_by(ConversationSummary.created_at.desc())
        .limit(summary_limit)
    )
    summaries = list(db.execute(stmt).scalars().all())
    return profile, summaries


def save_conversation_summary(
    db: Session, user_id: uuid.UUID, summary: str
) -> ConversationSummary:
    """写入对话摘要（不在此处 commit，交由调用方控制事务）。"""
    record = ConversationSummary(user_id=user_id, summary=summary)
    db.add(record)
    return record


def update_user_profile(
    db: Session, user_id: uuid.UUID, patch: dict
) -> UserProfile:
    """按 patch 合并更新画像字段（不 commit，交由调用方控制事务）。"""
    profile = db.get(UserProfile, user_id)
    if profile is None:
        profile = UserProfile(user_id=user_id, recent_topics=[])
        db.add(profile)
    for key, value in patch.items():
        if value is not None and hasattr(profile, key):
            setattr(profile, key, value)
    return profile


def get_summaries(
    db: Session, user_id: uuid.UUID, limit: int = 20
):
    stmt = (
        select(ConversationSummary)
        .where(ConversationSummary.user_id == user_id)
        .order_by(ConversationSummary.created_at.desc())
        .limit(limit)
    )
    return list(db.execute(stmt).scalars().all())


# ---------------- 守常通知 ----------------
def save_notification(
    db: Session, user_id: uuid.UUID, signal_type: SignalType, summary: str
) -> ShouchangNotification:
    notification = ShouchangNotification(
        user_id=user_id, signal_type=signal_type, summary=summary, notified=False
    )
    db.add(notification)
    db.commit()
    db.refresh(notification)
    return notification


def list_pending_notifications(
    db: Session, user_id: uuid.UUID, only_unread: bool = True
):
    stmt = select(ShouchangNotification).where(
        ShouchangNotification.user_id == user_id
    )
    if only_unread:
        stmt = stmt.where(ShouchangNotification.notified.is_(False))
    stmt = stmt.order_by(ShouchangNotification.created_at.desc())
    return list(db.execute(stmt).scalars().all())


def mark_notified(
    db: Session, notification_id: uuid.UUID, user_id: uuid.UUID
) -> Optional[ShouchangNotification]:
    """标记送达；非本人通知返回 None（防越权）。"""
    notification = db.get(ShouchangNotification, notification_id)
    if notification is None or notification.user_id != user_id:
        return None
    notification.notified = True
    db.commit()
    db.refresh(notification)
    return notification


# ---------------- 审计 ----------------
def create_audit_log(
    db: Session,
    user_id: Optional[uuid.UUID],
    action: str,
    detail_masked: Optional[str] = None,
) -> AuditLog:
    """写审计日志（detail_masked 仅存脱敏信息）。"""
    log = AuditLog(user_id=user_id, action=action, detail_masked=detail_masked)
    db.add(log)
    db.commit()
    return log