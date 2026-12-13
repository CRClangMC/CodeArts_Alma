"""守常通知模型（spec 6.3 / design 2.3.2）。"""

import enum
import uuid
from datetime import datetime, timezone

from sqlalchemy import Boolean, DateTime, Enum, ForeignKey, Index, Text, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


class SignalType(str, enum.Enum):
    """守常信号类型（预定义枚举，spec 6.3-2）。"""

    INACTIVE_LONG = "inactive_long"            # 久未互动
    ABNORMAL_SCHEDULE = "abnormal_schedule"    # 作息异常
    HOLIDAY = "holiday"                        # 节日 / 纪念日
    EMOTION_FLUCTUATION = "emotion_fluctuation"  # 情绪波动


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class ShouchangNotification(Base):
    __tablename__ = "shouchang_notifications"
    __table_args__ = (
        Index("idx_notification_user_notified", "user_id", "notified"),
    )

    notification_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        nullable=False,
    )
    signal_type: Mapped[SignalType] = mapped_column(
        Enum(SignalType, native_enum=False, length=32), nullable=False
    )
    summary: Mapped[str] = mapped_column(Text, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow
    )
    notified: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)