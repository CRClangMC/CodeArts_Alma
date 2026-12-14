"""认证路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session

from app.core.config import Settings, get_settings
from app.core.security import get_current_user_id
from app.schemas.auth import LoginRequest, MeResponse, TokenData
from app.schemas.common import ApiResponse
from app.services import auth_service
from app.services.rds import get_db

router = APIRouter(prefix="/auth", tags=["auth"])


@router.post("/login", response_model=ApiResponse[TokenData])
def login(
    payload: LoginRequest,
    db: Session = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> ApiResponse[TokenData]:
    data = auth_service.login(
        db,
        payload.username,
        payload.password,
        settings,
        client_type=payload.client_type,
    )
    return ApiResponse[TokenData](data=data)

@router.get("/me", response_model=ApiResponse[MeResponse])
def me(
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[MeResponse]:
    return ApiResponse[MeResponse](data=auth_service.get_me(db, user_id))