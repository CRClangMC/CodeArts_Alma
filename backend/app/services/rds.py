"""RDS 语义化数据访问层：get_db 依赖与全部语义化查询函数。

统一 SQLAlchemy 参数绑定，禁止字符串拼接 SQL；所有查询强制 user_id 过滤（P0 规则 8）。
engine / session 懒加载，避免导入即连接（便于测试注入）。
"""

import logging
import re
import uuid
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import create_engine, delete, select
from sqlalchemy.orm import Session, sessionmaker

from app.core.config import get_settings
from app.models import (
    AuditLog,
    ConversationSummary,
    DeviceHeartbeat,
    FallEvent,
    FallStatus,
    FamilyBinding,
    PrivacySetting,
    ShouchangNotification,
    ShouchangTriggerEvent,
    SignalType,
    ToolCallRecord,
    ToolResultStatus,
    TriggerSource,
    TriggerType,
    User,
    UserProfile,
    VisionResultStatus,
    VisionTapAudit,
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
    role: str = "elder",
) -> User:
    """创建用户并同步初始化空画像（design 2.3.2 生命周期策略）。"""
    user = User(
        username=username,
        password_hash=password_hash,
        real_name_enc=real_name_enc,
        phone_enc=phone_enc,
        role=role,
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

# ---------------- 第二轮：工具调用 / 摔倒 / 守常触发 / 心跳 / 识图审计 ----------------
_PHONE_MASK_RE = re.compile(r"(1[3-9]\d)\d{4}(\d{4})")


def _as_aware(value: Optional[datetime]) -> Optional[datetime]:
    """把可能为 naive 的时间补成 UTC aware，避免 SQLite 与 Postgres 比较差异。"""
    if value is None:
        return None
    if value.tzinfo is None:
        return value.replace(tzinfo=timezone.utc)
    return value


def mask_sensitive(obj):
    """递归掩码 dict/list/str 中的手机号（落库前脱敏，P0 规则 8）。"""
    if isinstance(obj, str):
        return _PHONE_MASK_RE.sub(r"\1****\2", obj)
    if isinstance(obj, dict):
        return {k: mask_sensitive(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [mask_sensitive(v) for v in obj]
    return obj


def save_tool_call_record(
    db: Session,
    user_id: uuid.UUID,
    tool_name: str,
    arguments: dict,
    result_status: ToolResultStatus,
    client_event_id: str,
) -> ToolCallRecord:
    """幂等写入工具调用回执（同 user+tool+client_event_id 只落一条）。"""
    stmt = select(ToolCallRecord).where(
        ToolCallRecord.user_id == user_id,
        ToolCallRecord.tool_name == tool_name,
        ToolCallRecord.client_event_id == client_event_id,
    )
    existing = db.execute(stmt).scalar_one_or_none()
    if existing is not None:
        return existing
    record = ToolCallRecord(
        user_id=user_id,
        tool_name=tool_name,
        arguments=mask_sensitive(arguments or {}),
        result_status=result_status,
        client_event_id=client_event_id,
    )
    db.add(record)
    db.commit()
    db.refresh(record)
    return record


def save_fall_event(
    db: Session,
    user_id: uuid.UUID,
    detected_at: datetime,
    accel_peak: float,
    gyro_peak: Optional[float],
    status: FallStatus,
    triggered_emergency: bool,
) -> FallEvent:
    event = FallEvent(
        user_id=user_id,
        detected_at=detected_at,
        accel_peak=accel_peak,
        gyro_peak=gyro_peak,
        status=status,
        triggered_emergency=triggered_emergency,
    )
    db.add(event)
    db.commit()
    db.refresh(event)
    return event


def list_fall_events(db: Session, user_id: uuid.UUID, limit: int = 20):
    stmt = (
        select(FallEvent)
        .where(FallEvent.user_id == user_id)
        .order_by(FallEvent.detected_at.desc())
        .limit(limit)
    )
    return list(db.execute(stmt).scalars().all())


def upsert_shouchang_trigger(
    db: Session,
    user_id: uuid.UUID,
    trigger_type: TriggerType,
    source: TriggerSource,
    detected_at: datetime,
    notified_family: bool,
    cooldown_until: Optional[datetime],
):
    """冷却去重：同 user+type 且 cooldown_until 未过期时返回 (False, existing)。"""
    now = datetime.now(timezone.utc)
    stmt = (
        select(ShouchangTriggerEvent)
        .where(
            ShouchangTriggerEvent.user_id == user_id,
            ShouchangTriggerEvent.trigger_type == trigger_type,
        )
        .order_by(ShouchangTriggerEvent.detected_at.desc())
        .limit(1)
    )
    latest = db.execute(stmt).scalar_one_or_none()
    latest_cd = _as_aware(latest.cooldown_until) if latest is not None else None
    if latest is not None and latest_cd is not None and latest_cd > now:
        return False, latest
    event = ShouchangTriggerEvent(
        user_id=user_id,
        trigger_type=trigger_type,
        source=source,
        detected_at=detected_at,
        notified_family=notified_family,
        cooldown_until=cooldown_until,
    )
    db.add(event)
    db.commit()
    db.refresh(event)
    return True, event


def upsert_device_heartbeat(
    db: Session,
    user_id: uuid.UUID,
    last_interaction_at: datetime,
    device_id: Optional[str] = None,
) -> DeviceHeartbeat:
    hb = db.get(DeviceHeartbeat, user_id)
    now = datetime.now(timezone.utc)
    if hb is None:
        hb = DeviceHeartbeat(
            user_id=user_id,
            last_interaction_at=last_interaction_at,
            last_heartbeat_at=now,
            device_id=device_id,
        )
        db.add(hb)
    else:
        hb.last_interaction_at = last_interaction_at
        hb.last_heartbeat_at = now
        if device_id is not None:
            hb.device_id = device_id
    db.commit()
    db.refresh(hb)
    return hb


def get_heartbeat_status(db: Session, user_id: uuid.UUID):
    """返回 (heartbeat 记录或 None, 距上次交互小时数或 None)。"""
    hb = db.get(DeviceHeartbeat, user_id)
    if hb is None:
        return None, None
    now = datetime.now(timezone.utc)
    hours_since = (now - _as_aware(hb.last_interaction_at)).total_seconds() / 3600.0
    return hb, hours_since


def save_vision_tap_audit(
    db: Session,
    user_id: uuid.UUID,
    trigger_at: datetime,
    target_screen: str,
    recognized_element: str,
    confidence: float,
    action: str,
    dial_number: str,
    result_status: VisionResultStatus,
    interrupted_by_user: bool,
    screenshot_ref: Optional[str] = None,
) -> VisionTapAudit:
    audit = VisionTapAudit(
        user_id=user_id,
        trigger_at=trigger_at,
        target_screen=target_screen,
        recognized_element=recognized_element,
        confidence=confidence,
        action=action,
        dial_number=dial_number,
        result_status=result_status,
        interrupted_by_user=interrupted_by_user,
        screenshot_ref=screenshot_ref,
    )
    db.add(audit)
    db.commit()
    db.refresh(audit)
    return audit


def list_vision_tap_audits(db: Session, user_id: uuid.UUID, limit: int = 20):
    stmt = (
        select(VisionTapAudit)
        .where(VisionTapAudit.user_id == user_id)
        .order_by(VisionTapAudit.trigger_at.desc())
        .limit(limit)
    )
    return list(db.execute(stmt).scalars().all())

# ---------------- 家属绑定与隐私 ----------------
def get_user_by_id(db: Session, user_id: uuid.UUID) -> Optional[User]:
    return db.get(User, user_id)


def create_family_binding(
    db: Session, elder_user_id: uuid.UUID, family_user_id: uuid.UUID
):
    """创建绑定（幂等）：已存在返回原记录与 False。"""
    stmt = select(FamilyBinding).where(
        FamilyBinding.elder_user_id == elder_user_id,
        FamilyBinding.family_user_id == family_user_id,
    )
    existing = db.execute(stmt).scalar_one_or_none()
    if existing is not None:
        return existing, False
    binding = FamilyBinding(
        elder_user_id=elder_user_id, family_user_id=family_user_id
    )
    db.add(binding)
    db.commit()
    db.refresh(binding)
    return binding, True


def is_family_bound(
    db: Session, elder_user_id: uuid.UUID, family_user_id: uuid.UUID
) -> bool:
    stmt = select(FamilyBinding.binding_id).where(
        FamilyBinding.elder_user_id == elder_user_id,
        FamilyBinding.family_user_id == family_user_id,
    )
    return db.execute(stmt).scalar_one_or_none() is not None


def list_bound_elders(db: Session, family_user_id: uuid.UUID):
    """家属视角：返回已绑定老人（仅 id 与用户名，不含敏感字段）。"""
    stmt = (
        select(FamilyBinding, User)
        .join(User, User.user_id == FamilyBinding.elder_user_id)
        .where(FamilyBinding.family_user_id == family_user_id)
        .order_by(FamilyBinding.created_at.asc())
    )
    rows = db.execute(stmt).all()
    return [
        {"elder_id": str(user.user_id), "elder_username": user.username}
        for _, user in rows
    ]


def delete_family_binding(
    db: Session, elder_user_id: uuid.UUID, family_user_id: uuid.UUID
) -> int:
    result = db.execute(
        delete(FamilyBinding).where(
            FamilyBinding.elder_user_id == elder_user_id,
            FamilyBinding.family_user_id == family_user_id,
        )
    )
    db.commit()
    return result.rowcount or 0


def get_or_create_privacy(db: Session, user_id: uuid.UUID) -> PrivacySetting:
    """读取隐私开关；首次访问创建默认（全部关闭）。"""
    setting = db.get(PrivacySetting, user_id)
    if setting is None:
        setting = PrivacySetting(user_id=user_id)
        db.add(setting)
        db.commit()
        db.refresh(setting)
    return setting


def update_privacy(
    db: Session, user_id: uuid.UUID, patch: dict
) -> PrivacySetting:
    """按 patch 更新隐私开关（仅允许两个布尔字段）。"""
    setting = get_or_create_privacy(db, user_id)
    for key in ("share_itinerary", "share_summary"):
        if key in patch:
            setattr(setting, key, bool(patch[key]))
    db.commit()
    db.refresh(setting)
    return setting