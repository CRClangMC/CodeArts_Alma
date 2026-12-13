"""陪伴对话路由：仅参数校验与转发（P0 规则 7）。"""

import logging
import uuid

from fastapi import APIRouter, BackgroundTasks, Depends
from sqlalchemy.orm import Session

from app.core.config import Settings, get_settings
from app.core.security import get_current_user_id
from app.schemas.chat import ChatMessageReply, ChatMessageRequest
from app.schemas.common import ApiResponse
from app.services import chat_service, memory_service
from app.services.rds import get_db, get_session_factory

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/chat", tags=["chat"])


def _background_summarize(user_id: uuid.UUID, dialog: str) -> None:
    """后台异步提炼摘要与画像，独立会话；失败仅记录日志，不影响主链路。"""
    session = get_session_factory()()
    try:
        memory_service.summarize_and_update(session, user_id, dialog)
    except (OSError, RuntimeError, ValueError) as exc:
        logger.warning("后台摘要提炼失败：%s", type(exc).__name__)
    finally:
        session.close()


@router.post("/message", response_model=ApiResponse[ChatMessageReply])
def send_message(
    payload: ChatMessageRequest,
    background_tasks: BackgroundTasks,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> ApiResponse[ChatMessageReply]:
    reply = chat_service.handle_message(db, user_id, payload.content, settings)
    dialog = f"用户：{payload.content}\n知叙：{reply.reply_text}"
    background_tasks.add_task(_background_summarize, user_id, dialog)
    return ApiResponse[ChatMessageReply](data=reply)