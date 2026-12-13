"""守常通知契约（spec 5.3 / 6.3）。"""

import uuid
from datetime import datetime
from typing import List

from pydantic import BaseModel, Field

from app.models.shouchang_notification import SignalType


class NotificationItem(BaseModel):
    """单条守常通知。"""

    notification_id: uuid.UUID
    signal_type: SignalType
    summary: str
    created_at: datetime
    notified: bool


class NotificationListResponse(BaseModel):
    """守常通知列表响应。"""

    items: List[NotificationItem] = Field(default_factory=list)


class AckResponse(BaseModel):
    """送达回执响应。"""

    notification_id: uuid.UUID
    notified: bool