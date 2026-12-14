"""陪伴对话契约（spec 5.1）。"""

from enum import Enum
from typing import Any, Dict, List, Optional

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

class ChatStreamRequest(BaseModel):
    """流式对话请求（content 非空）。"""

    content: str = Field(..., min_length=1, max_length=2000)
    input_type: InputType = InputType.TEXT
    tools: Optional[List[Dict[str, Any]]] = Field(
        default=None, description="客户端 ToolRegistry 维护的 tools 声明，原样透传"
    )
    tool_result: Optional[str] = Field(
        default=None, max_length=2000, description="上一轮本地工具执行结果，仅拼入提示"
    )
    tool_calls: Optional[List[Dict[str, Any]]] = Field(
        default=None,
        description="上一轮模型返回的 tool_calls，用于构造标准 assistant/tool 消息",
    )
    task_id: Optional[str] = Field(
        default=None,
        max_length=64,
        pattern=r"^[A-Za-z0-9_:-]{1,64}$",
        description="客户端任务会话标识，仅用于日志关联",
    )


class StreamEventType(str, Enum):
    """SSE 事件类型。"""

    DELTA = "delta"
    TOOL_CALL = "tool_call"
    DONE = "done"
    ERROR = "error"


class StreamEventData(BaseModel):
    """SSE 事件数据载荷。"""

    delta: Optional[str] = None
    tool_calls: Optional[List[dict]] = None
    trace_id: Optional[str] = None
    message: Optional[str] = None


class StreamEvent(BaseModel):
    """SSE 事件帧模型（供文档/契约参考）。"""

    event: StreamEventType
    data: StreamEventData