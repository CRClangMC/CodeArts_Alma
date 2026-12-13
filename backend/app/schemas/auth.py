"""认证契约（spec 5.5）。"""

from pydantic import BaseModel, Field


class LoginRequest(BaseModel):
    """登录请求。"""

    username: str = Field(..., min_length=1, max_length=64, description="登录账号")
    password: str = Field(..., min_length=1, max_length=128, description="登录口令")


class TokenData(BaseModel):
    """登录成功返回的令牌数据。"""

    access_token: str
    token_type: str = "bearer"
    expires_in: int