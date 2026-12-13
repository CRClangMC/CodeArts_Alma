"""守常路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, Depends, Query
from sqlalchemy.orm import Session

from app.core.security import get_current_user_id
from app.schemas.common import ApiResponse
from app.schemas.shouchang import AckResponse, NotificationListResponse
from app.services import shouchang_service
from app.services.rds import get_db

router = APIRouter(prefix="/shouchang", tags=["shouchang"])


@router.get("/notifications", response_model=ApiResponse[NotificationListResponse])
def list_notifications(
    only_unread: bool = Query(default=True),
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[NotificationListResponse]:
    items = shouchang_service.list_notifications(db, user_id, only_unread)
    return ApiResponse[NotificationListResponse](
        data=NotificationListResponse(items=items)
    )


@router.post(
    "/notifications/{notification_id}/ack", response_model=ApiResponse[AckResponse]
)
def ack_notification(
    notification_id: uuid.UUID,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
) -> ApiResponse[AckResponse]:
    item = shouchang_service.ack_notification(db, user_id, notification_id)
    return ApiResponse[AckResponse](
        data=AckResponse(
            notification_id=item.notification_id, notified=item.notified
        )
    )