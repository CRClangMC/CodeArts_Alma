"""陪伴对话契约（spec 5.1）。"""

from enum import Enum

from pydantic import BaseModel, Field


class InputType(str, Enum):
    """输入来源。"""

    TEXT = "text"
    VOICE = "voice"


class ChatMessageRequest(BaseModel):
    """发送消息请求。空消息由服务层判别并返回 CHAT_EMPTY 引导。"""

    content: str = Field(default="", max_length=2000, description="文本或语音转写文本")
    input_type: InputType = InputType.TEXT


class ChatMessageReply(BaseModel):
    """知叙回应。"""

    reply_text: str
    reply_voice_hint: str = "normal"
    trace_id: str