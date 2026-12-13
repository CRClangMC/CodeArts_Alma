"""生活助手路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends

from app.core.security import get_current_user_id
from app.schemas.common import ApiResponse
from app.schemas.life import TimeReply, TimeRequest, WeatherReply, WeatherRequest
from app.services import life_service

router = APIRouter(prefix="/life", tags=["life"])


@router.post("/weather", response_model=ApiResponse[WeatherReply])
def weather(
    payload: WeatherRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
) -> ApiResponse[WeatherReply]:
    return ApiResponse[WeatherReply](data=life_service.query_weather(payload.location))


@router.post("/time", response_model=ApiResponse[TimeReply])
def current_time(
    payload: TimeRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
) -> ApiResponse[TimeReply]:
    return ApiResponse[TimeReply](data=life_service.query_time())