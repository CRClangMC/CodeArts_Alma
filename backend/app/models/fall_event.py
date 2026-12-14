"""摔倒事件模型（spec 6.6 / design 2.3.2）。"""

import enum
import uuid
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import Boolean, DateTime, Enum, Float, ForeignKey, Index, Integer, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class FallStatus(str, enum.Enum):
    SUSPECTED = "疑似"
    CONFIRMED = "已确认"
    CANCELLED = "已取消"


class FallEvent(Base):
    __tablename__ = "fall_events"
    __table_args__ = (Index("idx_fall_user_detected", "user_id", "detected_at"),)

    fall_event_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        nullable=False,
    )
    detected_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow
    )
    accel_peak: Mapped[float] = mapped_column(Float, nullable=False)
    gyro_peak: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    status: Mapped[FallStatus] = mapped_column(
        Enum(FallStatus, native_enum=False, length=16), nullable=False
    )
    triggered_emergency: Mapped[bool] = mapped_column(
        Boolean, nullable=False, default=False
    )
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)