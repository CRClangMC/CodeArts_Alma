"""公共响应契约：统一成功体与错误体。"""

from typing import Generic, Optional, TypeVar

from pydantic import BaseModel

T = TypeVar("T")


class ApiResponse(BaseModel, Generic[T]):
    """统一成功响应体：data 承载业务载荷。"""

    data: T


class ErrorBody(BaseModel):
    """统一错误响应体（不含技术栈信息）。"""

    code: str
    message: str
    trace_id: Optional[str] = None