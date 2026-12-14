"""业务异常类型与统一错误响应体（{code, message, trace_id}）。

message 一律为适老可读文案，不暴露技术栈或堆栈信息（DFX 4.4）。
"""

from typing import Optional


class AppError(Exception):
    """业务异常基类：携带 HTTP 状态码、业务码与可读文案。"""

    def __init__(
        self,
        code: str,
        message: str,
        status_code: int = 400,
        trace_id: Optional[str] = None,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code
        self.trace_id = trace_id


class AuthInvalidError(AppError):
    """凭据错误。"""

    def __init__(self) -> None:
        super().__init__("AUTH_INVALID", "账号或密码不正确", 401)


class TokenExpiredError(AppError):
    """令牌无效或过期。"""

    def __init__(self) -> None:
        super().__init__("TOKEN_EXPIRED", "登录已过期，请重新登录", 401)


class ForbiddenError(AppError):
    """越权访问。"""

    def __init__(self) -> None:
        super().__init__("FORBIDDEN", "无权限访问该内容", 403)


class NotFoundError(AppError):
    """资源不存在。"""

    def __init__(self, message: str = "没有找到相关内容") -> None:
        super().__init__("NOT_FOUND", message, 404)


class ChatEmptyError(AppError):
    """空消息或不可识别。"""

    def __init__(self) -> None:
        super().__init__("CHAT_EMPTY", "没听清，您再说一遍好吗？", 400)


class ChatTimeoutError(AppError):
    """编排服务超时。"""

    def __init__(self) -> None:
        super().__init__("CHAT_TIMEOUT", "知叙有点走神，稍等我们再聊", 503)


class ProfileInvalidError(AppError):
    """画像字段校验失败。"""

    def __init__(self, message: str = "填写的信息需要调整") -> None:
        super().__init__("PROFILE_INVALID", message, 422)


class LocationRequiredError(AppError):
    """天气查询缺地点。"""

    def __init__(self) -> None:
        super().__init__("LOCATION_REQUIRED", "您想查哪个城市的天气呀？", 400)


class WeatherUnavailableError(AppError):
    """天气服务不可用。"""

    def __init__(self) -> None:
        super().__init__("WEATHER_UNAVAILABLE", "这会儿查不到天气，过会儿再帮您看", 503)

class DeepSeekUnavailableError(AppError):
    """推理引擎不可用（未配置 Key / 超时 / 断网 / 上游错误）。"""

    def __init__(self) -> None:
        super().__init__("AI_UNAVAILABLE", "知叙有点走神，稍等我们再聊", 503)