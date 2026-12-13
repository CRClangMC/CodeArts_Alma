"""用户画像模型（spec 6.1 / design 2.3.2）。

字段与 spec 术语严格对齐：preferred_name / recent_topics / unfinished_topic / emotional_baseline。
recent_topics 在 PostgreSQL 上使用 JSONB，其它方言降级为通用 JSON（便于测试）。
"""

import enum
import uuid
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import JSON, DateTime, Enum, ForeignKey, Integer, String, Uuid
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


class EmotionalBaseline(str, enum.Enum):
    """情感基线档位（用于识别情绪异常波动）。"""

    CALM = "calm"        # 平静
    CHEERFUL = "cheerful"  # 开朗
    LOW = "low"          # 低落
    ANXIOUS = "anxious"  # 焦虑


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class UserProfile(Base):
    __tablename__ = "user_profiles"

    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("users.user_id", ondelete="CASCADE"),
        primary_key=True,
    )
    preferred_name: Mapped[Optional[str]] = mapped_column(String(20), nullable=True)
    recent_topics: Mapped[list] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=False, default=list
    )
    unfinished_topic: Mapped[Optional[str]] = mapped_column(String(255), nullable=True)
    emotional_baseline: Mapped[Optional[EmotionalBaseline]] = mapped_column(
        Enum(EmotionalBaseline, native_enum=False, length=32), nullable=True
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, default=_utcnow, onupdate=_utcnow
    )
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)