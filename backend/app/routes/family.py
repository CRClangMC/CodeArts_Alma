"""家属协同路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session

from app.core.security import get_current_user_id
from app.schemas.common import ApiResponse
from app.schemas.family import (
    BindRequest,
    BindResponse,
    ElderItem,
    ElderListResponse,
    ElderOverviewResponse,
    PrivacySettingResponse,
    PrivacyUpdateRequest,
    UnbindResponse,
)
from app.services import family_service
from app.services.rds import get_db

router = APIRouter(prefix="/family", tags=["family"])


@router.post("/bind", response_model=ApiResponse[BindResponse])
def bind_elder(
    payload: BindRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[BindResponse]:
    data = family_service.bind_elder(db, user_id, payload.elder_username)
    return ApiResponse[BindResponse](data=BindResponse(**data))


@router.get("/elders", response_model=ApiResponse[ElderListResponse])
def list_elders(
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[ElderListResponse]:
    rows = family_service.list_elders(db, user_id)
    items = [ElderItem(**row) for row in rows]
    return ApiResponse[ElderListResponse](data=ElderListResponse(items=items))


@router.delete("/elders/{elder_id}", response_model=ApiResponse[UnbindResponse])
def unbind_elder(
    elder_id: uuid.UUID,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[UnbindResponse]:
    data = family_service.unbind(db, user_id, elder_id)
    return ApiResponse[UnbindResponse](data=UnbindResponse(**data))


@router.get("/privacy", response_model=ApiResponse[PrivacySettingResponse])
def get_privacy(
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[PrivacySettingResponse]:
    data = family_service.get_privacy(db, user_id)
    return ApiResponse[PrivacySettingResponse](
        data=PrivacySettingResponse(**data)
    )


@router.put("/privacy", response_model=ApiResponse[PrivacySettingResponse])
def update_privacy(
    payload: PrivacyUpdateRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[PrivacySettingResponse]:
    patch = payload.model_dump(exclude_none=True)
    data = family_service.update_privacy(db, user_id, patch)
    return ApiResponse[PrivacySettingResponse](
        data=PrivacySettingResponse(**data)
    )


@router.get(
    "/elders/{elder_id}/overview",
    response_model=ApiResponse[ElderOverviewResponse],
)
def elder_overview(
    elder_id: uuid.UUID,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[ElderOverviewResponse]:
    data = family_service.elder_overview(db, user_id, elder_id)
    return ApiResponse[ElderOverviewResponse](data=ElderOverviewResponse(**data))