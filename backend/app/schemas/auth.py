"""认证契约（spec 5.5）。"""

import uuid
from typing import Optional

from pydantic import BaseModel, Field


class LoginRequest(BaseModel):
    """登录请求。"""

    username: str = Field(..., min_length=1, max_length=64, description="登录账号")
    password: str = Field(..., min_length=1, max_length=128, description="登录口令")
    client_type: Optional[str] = Field(
        default=None, max_length=16, description="端类型：elder / family；缺省不校验"
    )


class TokenData(BaseModel):
    """登录成功返回的令牌数据。"""

    access_token: str
    token_type: str = "bearer"
    expires_in: int
    role: Optional[str] = None


class MeResponse(BaseModel):
    """当前使用者基础信息（不含姓名/手机号明文）。"""

    user_id: uuid.UUID
    username: str
    preferred_name: Optional[str] = None
    role: Optional[str] = None