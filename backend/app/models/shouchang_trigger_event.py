"""守常触发事件模型（spec 6.7 / design 2.3.2）。"""

import enum
import uuid
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import Boolean, DateTime, Enum, ForeignKey, Index, Integer, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class TriggerType(str, enum.Enum):
    KEYWORD = "关键词拦截"
    SENSOR = "传感器拦截"
    HEARTBEAT = "心跳超时"
    SILENCE = "静音异常"
    PROACTIVE = "主动关怀"


class TriggerSource(str, enum.Enum):
    TEXT = "文本"
    SENSOR = "传感器"
    HEARTBEAT = "心跳"
    RECORDING = "录音"


class ShouchangTriggerEvent(Base):
    __tablename__ = "shouchang_trigger_events"
    __table_args__ = (
        Index("idx_trigger_user_type_detected", "user_id", "trigger_type", "detected_at"),
    )

    trigger_event_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        nullable=False,
    )
    trigger_type: Mapped[TriggerType] = mapped_column(
        Enum(TriggerType, native_enum=False, length=16), nullable=False
    )
    source: Mapped[TriggerSource] = mapped_column(
        Enum(TriggerSource, native_enum=False, length=16), nullable=False
    )
    detected_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow
    )
    notified_family: Mapped[bool] = mapped_column(
        Boolean, nullable=False, default=False
    )
    cooldown_until: Mapped[Optional[datetime]] = mapped_column(
        DateTime(timezone=True), nullable=True
    )
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)