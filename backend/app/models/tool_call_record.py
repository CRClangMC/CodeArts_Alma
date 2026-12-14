"""工具调用回执模型（spec 6.5 / design 2.3.2）。arguments 落库前脱敏。"""

import enum
import uuid
from datetime import datetime, timezone

from sqlalchemy import (
    JSON,
    DateTime,
    Enum,
    ForeignKey,
    Index,
    Integer,
    String,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class ToolResultStatus(str, enum.Enum):
    SUCCESS = "成功"
    FAILED = "失败"
    CANCELLED = "取消"


class ToolCallRecord(Base):
    __tablename__ = "tool_call_records"
    __table_args__ = (
        UniqueConstraint(
            "user_id", "tool_name", "client_event_id", name="uq_tool_user_tool_event"
        ),
        Index("idx_tool_call_user_created", "user_id", "created_at"),
    )

    tool_call_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        nullable=False,
    )
    tool_name: Mapped[str] = mapped_column(String(64), nullable=False)
    arguments: Mapped[dict] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=False, default=dict
    )
    result_status: Mapped[ToolResultStatus] = mapped_column(
        Enum(ToolResultStatus, native_enum=False, length=16), nullable=False
    )
    client_event_id: Mapped[str] = mapped_column(String(64), nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow
    )
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)