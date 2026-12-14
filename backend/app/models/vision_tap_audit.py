"""识图点击审计模型（spec 6.9 / design 2.3.2）。截图仅存脱敏引用，禁原图。"""

import enum
import uuid
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import (
    Boolean,
    CheckConstraint,
    DateTime,
    Enum,
    Float,
    ForeignKey,
    Index,
    Integer,
    String,
    Uuid,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class VisionResultStatus(str, enum.Enum):
    SUCCESS = "成功"
    FAILED = "失败"
    CANCELLED = "取消"
    INTERRUPTED = "中断"


class VisionTapAudit(Base):
    __tablename__ = "vision_tap_audits"
    __table_args__ = (
        CheckConstraint("confidence >= 0 AND confidence <= 1", name="ck_vision_confidence"),
        Index("idx_vision_user_trigger", "user_id", "trigger_at"),
    )

    audit_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        nullable=False,
    )
    trigger_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow
    )
    target_screen: Mapped[str] = mapped_column(String(64), nullable=False)
    recognized_element: Mapped[str] = mapped_column(String(64), nullable=False)
    confidence: Mapped[float] = mapped_column(Float, nullable=False)
    action: Mapped[str] = mapped_column(String(64), nullable=False)
    dial_number: Mapped[str] = mapped_column(
        String(16), nullable=False, default="10086"
    )
    result_status: Mapped[VisionResultStatus] = mapped_column(
        Enum(VisionResultStatus, native_enum=False, length=16), nullable=False
    )
    interrupted_by_user: Mapped[bool] = mapped_column(
        Boolean, nullable=False, default=False
    )
    screenshot_ref: Mapped[Optional[str]] = mapped_column(String(128), nullable=True)
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)