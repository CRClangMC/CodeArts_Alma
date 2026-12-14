"""事件路由：仅 Pydantic 校验 + 转发 service（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session

from app.core.security import get_current_user_id
from app.schemas.common import ApiResponse
from app.schemas.event import (
    FallEventRequest,
    HeartbeatRequest,
    HeartbeatStatusResponse,
    ShouchangTriggerRequest,
    ToolCallEventRequest,
    VisionTapAuditRequest,
)
from app.services import event_service
from app.services.rds import get_db

router = APIRouter(prefix="/events", tags=["events"])


@router.post("/tool-call", response_model=ApiResponse[dict])
def tool_call(
    payload: ToolCallEventRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[dict]:
    return ApiResponse[dict](data=event_service.record_tool_call(db, user_id, payload))


@router.post("/fall", response_model=ApiResponse[dict])
def fall(
    payload: FallEventRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[dict]:
    return ApiResponse[dict](data=event_service.record_fall(db, user_id, payload))


@router.post("/shouchang-trigger", response_model=ApiResponse[dict])
def shouchang_trigger(
    payload: ShouchangTriggerRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[dict]:
    return ApiResponse[dict](data=event_service.record_trigger(db, user_id, payload))


@router.post("/heartbeat", response_model=ApiResponse[dict])
def heartbeat(
    payload: HeartbeatRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[dict]:
    return ApiResponse[dict](data=event_service.record_heartbeat(db, user_id, payload))


@router.get("/heartbeat/status", response_model=ApiResponse[HeartbeatStatusResponse])
def heartbeat_status(
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[HeartbeatStatusResponse]:
    data = event_service.get_heartbeat_status(db, user_id)
    return ApiResponse[HeartbeatStatusResponse](data=HeartbeatStatusResponse(**data))


@router.post("/vision-tap", response_model=ApiResponse[dict])
def vision_tap(
    payload: VisionTapAuditRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[dict]:
    return ApiResponse[dict](data=event_service.record_vision_tap(db, user_id, payload))