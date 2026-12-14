"""记忆与画像契约（spec 5.2 / 6.1 / 6.2）。"""

from datetime import datetime
from typing import List, Optional

from pydantic import BaseModel, Field, field_validator

from app.models.user_profile import EmotionalBaseline


class ProfileResponse(BaseModel):
    """用户画像响应。"""

    preferred_name: Optional[str] = None
    recent_topics: List[str] = Field(default_factory=list)
    unfinished_topic: Optional[str] = None
    emotional_baseline: Optional[EmotionalBaseline] = None


class ProfileUpdateRequest(BaseModel):
    """画像合并更新请求（家属协助场景），字段均可选。"""

    preferred_name: Optional[str] = Field(default=None, max_length=20)
    recent_topics: Optional[List[str]] = None
    unfinished_topic: Optional[str] = Field(default=None, max_length=255)
    emotional_baseline: Optional[EmotionalBaseline] = None

    @field_validator("preferred_name")
    @classmethod
    def _check_preferred_name(cls, value: Optional[str]) -> Optional[str]:
        if value is not None:
            value = value.strip()
            if not 1 <= len(value) <= 20:
                raise ValueError("称呼需为 1 到 20 个字")
        return value


class SummaryItem(BaseModel):
    """单条对话摘要。"""

    summary: str
    created_at: datetime


class SummaryListResponse(BaseModel):
    """摘要列表响应（按时间倒序）。"""

    items: List[SummaryItem] = Field(default_factory=list)

class ArchiveRequest(BaseModel):
    """会话归档请求：客户端把本轮对话拼成文本，服务端提炼摘要并清空 Redis 会话。"""

    dialog: str = Field(min_length=1, max_length=20000)


class ArchiveResponse(BaseModel):
    """会话归档结果。"""

    archived: bool = False
    summary: Optional[str] = None