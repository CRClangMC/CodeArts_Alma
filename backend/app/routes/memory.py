"""记忆与画像路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends, Query
from sqlalchemy.orm import Session

from app.core.security import get_current_user_id
from app.schemas.common import ApiResponse
from app.schemas.memory import (
    ArchiveRequest,
    ArchiveResponse,
    ProfileResponse,
    ProfileUpdateRequest,
    SummaryItem,
    SummaryListResponse,
)
from app.services import memory_service
from app.services.rds import get_db

router = APIRouter(prefix="/memory", tags=["memory"])


def _to_profile_response(profile) -> ProfileResponse:
    if profile is None:
        return ProfileResponse()
    return ProfileResponse(
        preferred_name=profile.preferred_name,
        recent_topics=list(profile.recent_topics or []),
        unfinished_topic=profile.unfinished_topic,
        emotional_baseline=profile.emotional_baseline,
    )


@router.get("/profile", response_model=ApiResponse[ProfileResponse])
def get_profile(
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[ProfileResponse]:
    profile = memory_service.get_profile(db, user_id)
    return ApiResponse[ProfileResponse](data=_to_profile_response(profile))


@router.put("/profile", response_model=ApiResponse[ProfileResponse])
def update_profile(
    payload: ProfileUpdateRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[ProfileResponse]:
    patch = payload.model_dump(exclude_none=True)
    profile = memory_service.update_profile(db, user_id, patch)
    return ApiResponse[ProfileResponse](data=_to_profile_response(profile))


@router.get("/summaries", response_model=ApiResponse[SummaryListResponse])
def list_summaries(
    limit: int = Query(default=20, ge=1, le=100),
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[SummaryListResponse]:
    rows = memory_service.list_summaries(db, user_id, limit)
    items = [SummaryItem(summary=row.summary, created_at=row.created_at) for row in rows]
    return ApiResponse[SummaryListResponse](data=SummaryListResponse(items=items))

@router.post("/archive", response_model=ApiResponse[ArchiveResponse])
def archive_conversation(
    payload: ArchiveRequest,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[ArchiveResponse]:
    summary = memory_service.archive_conversation(db, user_id, payload.dialog)
    return ApiResponse[ArchiveResponse](
        data=ArchiveResponse(archived=True, summary=summary)
    )