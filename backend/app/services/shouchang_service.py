"""守常关怀服务：信号判定 + 冷却去重 + 关怀语生成 + 通知落库 + 状态流转（spec 5.3）。"""

import logging
import uuid
from typing import List, Optional

from sqlalchemy.orm import Session

from app.core.exceptions import ForbiddenError, NotFoundError
from app.models.shouchang_notification import ShouchangNotification, SignalType
from app.schemas.shouchang import NotificationItem
from app.services import codearts_client, rds, redis_client

logger = logging.getLogger(__name__)

_COOLDOWN_SECONDS = 6 * 3600  # 同类信号 6 小时冷却


def _cooldown_key(user_id: uuid.UUID, signal_type: SignalType) -> str:
    return f"alma:shouchang:cooldown:{user_id}:{signal_type.value}"


def _in_cooldown(user_id: uuid.UUID, signal_type: SignalType) -> bool:
    try:
        return redis_client.get_client().exists(_cooldown_key(user_id, signal_type)) == 1
    except (OSError, RuntimeError) as exc:
        logger.warning("冷却键读取失败，按未冷却处理：%s", type(exc).__name__)
        return False


def _set_cooldown(user_id: uuid.UUID, signal_type: SignalType) -> None:
    try:
        redis_client.get_client().set(
            _cooldown_key(user_id, signal_type), "1", ex=_COOLDOWN_SECONDS
        )
    except (OSError, RuntimeError) as exc:
        logger.warning("冷却键写入失败：%s", type(exc).__name__)


def _to_item(notification: ShouchangNotification) -> NotificationItem:
    return NotificationItem(
        notification_id=notification.notification_id,
        signal_type=notification.signal_type,
        summary=notification.summary,
        created_at=notification.created_at,
        notified=notification.notified,
    )


def trigger_signal(
    db: Session, user_id: uuid.UUID, signal_type: SignalType
) -> Optional[NotificationItem]:
    """触发一次守常关怀：冷却期内跳过，否则生成关怀语并落库。"""
    if _in_cooldown(user_id, signal_type):
        logger.info(
            "shouchang.trigger 冷却跳过 user_id=%s signal=%s",
            str(user_id),
            signal_type.value,
        )
        return None
    profile = rds.get_user_profile(db, user_id)
    profile_hint = {"preferred_name": profile.preferred_name} if profile else {}
    care_text = codearts_client.generate_care_message(signal_type, profile_hint)
    notification = rds.save_notification(db, user_id, signal_type, care_text)
    _set_cooldown(user_id, signal_type)
    logger.info(
        "shouchang.trigger 已触发 user_id=%s signal=%s",
        str(user_id),
        signal_type.value,
    )
    return _to_item(notification)


def list_notifications(
    db: Session, user_id: uuid.UUID, only_unread: bool = True
) -> List[NotificationItem]:
    return [
        _to_item(n)
        for n in rds.list_pending_notifications(db, user_id, only_unread)
    ]


def ack_notification(
    db: Session, user_id: uuid.UUID, notification_id: uuid.UUID
) -> NotificationItem:
    """送达回执：非本人 403、不存在 404。"""
    notification = db.get(ShouchangNotification, notification_id)
    if notification is None:
        raise NotFoundError()
    if notification.user_id != user_id:
        raise ForbiddenError()
    notification.notified = True
    db.commit()
    db.refresh(notification)
    return _to_item(notification)


def generate_due_notifications(
    db: Session,
    signal_type: SignalType = SignalType.INACTIVE_LONG,
    user_ids: Optional[List[uuid.UUID]] = None,
) -> int:
    """调度入口：对给定用户触发指定守常信号（信号判定由编排 / 事件层提供）。"""
    if not user_ids:
        logger.info("shouchang.trigger 无待处理信号源")
        return 0
    count = 0
    for user_id in user_ids:
        if trigger_signal(db, user_id, signal_type) is not None:
            count += 1
    return count