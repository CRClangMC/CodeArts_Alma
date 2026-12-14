"""事件上报契约（spec 5.11/5.12/5.13，强类型，禁万能 dict 体）。"""

from datetime import datetime
from typing import Optional

from pydantic import BaseModel, Field

from app.models.fall_event import FallStatus
from app.models.shouchang_trigger_event import TriggerSource, TriggerType
from app.models.tool_call_record import ToolResultStatus
from app.models.vision_tap_audit import VisionResultStatus


class ToolCallEventRequest(BaseModel):
    tool_name: str = Field(..., min_length=1, max_length=64)
    arguments: dict = Field(default_factory=dict)
    result_status: ToolResultStatus
    client_event_id: str = Field(..., min_length=1, max_length=64)


class FallEventRequest(BaseModel):
    detected_at: datetime
    accel_peak: float
    gyro_peak: Optional[float] = None
    status: FallStatus
    triggered_emergency: bool = False


class ShouchangTriggerRequest(BaseModel):
    trigger_type: TriggerType
    source: TriggerSource
    detected_at: datetime
    notified_family: bool = False
    cooldown_until: Optional[datetime] = None


class HeartbeatRequest(BaseModel):
    last_interaction_at: datetime
    device_id: Optional[str] = Field(default=None, max_length=64)


class HeartbeatStatusResponse(BaseModel):
    need_alert: bool
    hours_since: Optional[float] = None
    last_interaction_at: Optional[datetime] = None


class VisionTapAuditRequest(BaseModel):
    trigger_at: datetime
    target_screen: str = Field(..., max_length=64)
    recognized_element: str = Field(..., max_length=64)
    confidence: float = Field(..., ge=0, le=1)
    action: str = Field(..., max_length=64)
    dial_number: str = Field(default="10086", max_length=16)
    result_status: VisionResultStatus
    interrupted_by_user: bool = False
    screenshot_ref: Optional[str] = Field(default=None, max_length=128)