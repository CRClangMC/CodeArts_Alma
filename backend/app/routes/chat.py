"""陪伴对话路由：仅参数校验与转发（P0 规则 7）。"""

import uuid

from fastapi import APIRouter, BackgroundTasks, Depends
from fastapi.responses import StreamingResponse
from sqlalchemy.orm import Session

from app.core.config import Settings, get_settings
from app.core.security import get_current_user_id
from app.schemas.chat import ChatMessageReply, ChatMessageRequest, ChatStreamRequest
from app.schemas.common import ApiResponse
from app.services import chat_service, memory_service
from app.services.rds import get_db

router = APIRouter(prefix="/chat", tags=["chat"])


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
    background_tasks.add_task(memory_service.summarize_in_background, user_id, dialog)
    return ApiResponse[ChatMessageReply](data=reply)

@router.post("/stream")
def chat_stream(
    payload: ChatStreamRequest,
    background_tasks: BackgroundTasks,
    user_id: uuid.UUID = Depends(get_current_user_id),
    db: Session = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> StreamingResponse:
    """SSE 流式对话：逐帧返回 delta / tool_call / done / error。"""
    return StreamingResponse(
        chat_service.handle_stream(
            db,
            user_id,
            payload.content,
            settings,
            tools=payload.tools,
            tool_result=payload.tool_result,
            tool_calls=payload.tool_calls,
            task_id=payload.task_id,
            background_tasks=background_tasks,
        ),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )