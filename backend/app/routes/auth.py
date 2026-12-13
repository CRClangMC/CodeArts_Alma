"""认证路由：仅参数校验与转发（P0 规则 7）。"""

from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session

from app.core.config import Settings, get_settings
from app.schemas.auth import LoginRequest, TokenData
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
    data = auth_service.login(db, payload.username, payload.password, settings)
    return ApiResponse[TokenData](data=data)