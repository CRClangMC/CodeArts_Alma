"""应用配置中心：全部配置经环境变量 / .env 读取，代码零硬编码（P0 规则 1）。

所有敏感凭据（RDS / Redis 口令、CodeArts Token、天气 Key、JWT 密钥、字段加密密钥）
均从环境变量注入，仓库只提交 `.env.example` 占位（见 backend/.env.example）。
"""

from functools import lru_cache
from typing import Optional
from urllib.parse import quote_plus

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """全局配置，字段名与 .env 变量一一对应。"""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=True,
    )

    # ---------- 应用 ----------
    APP_NAME: str = "Alma"
    APP_ENV: str = "development"
    API_V1_PREFIX: str = "/api/v1"

    # ---------- 华为云 RDS（PostgreSQL）----------
    RDS_HOST: str = "localhost"
    RDS_PORT: int = 5432
    RDS_USER: str = "alma"
    RDS_PASSWORD: str = ""
    RDS_DBNAME: str = "alma"

    # ---------- Redis 会话缓存 ----------
    REDIS_HOST: str = "localhost"
    REDIS_PORT: int = 6379
    REDIS_PASSWORD: Optional[str] = None

    # ---------- CodeArts Agent 编排接口（唯一模型调用出口）----------
    CODEARTS_AGENT_ENDPOINT: str = ""
    CODEARTS_AGENT_TOKEN: str = ""
    CODEARTS_TIMEOUT_SECONDS: float = 8.0

    # ---------- 天气数据源 ----------
    WEATHER_API_KEY: str = ""

    # ---------- JWT 鉴权 ----------
    JWT_SECRET: str = ""
    JWT_ALGORITHM: str = "HS256"
    JWT_EXPIRE_MINUTES: int = 30

    # ---------- 敏感字段加密（真实姓名 / 手机号）----------
    FIELD_ENC_KEY: str = ""

    # ---------- 会话上下文 TTL（秒）----------
    SESSION_TTL_SECONDS: int = 1800

    # ---------- 家长接口严格角色校验（默认关闭；开启后非 family 调 /family/bind、/family/elders 返回 403）----------
    FAMILY_STRICT_ROLE: bool = False

    # ---------- 演示种子账号（可选，供首次联调登录；生产请务必修改口令或关闭）----------
    DEMO_USERNAME: str = "demo"
    DEMO_PASSWORD: str = "demo1234"

    # ---------- DeepSeek 推理引擎（OpenAI 兼容；Key 仅后端 .env，严禁外泄）----------
    DEEPSEEK_API_KEY: str = ""
    DEEPSEEK_BASE_URL: str = "https://api.deepseek.com/v1"
    DEEPSEEK_MODEL: str = "deepseek-chat"
    DEEPSEEK_TIMEOUT_SECONDS: float = 8.0

    # ---------- 摔倒 / 静音 / 心跳阈值（可配，零硬编码）----------
    FALL_ACCEL_FREE_G: float = 0.3
    FALL_ACCEL_IMPACT_G: float = 2.5
    FALL_COUNTDOWN_SECONDS: int = 10
    SILENCE_TRIGGER_SECONDS: int = 10
    HEARTBEAT_ALERT_HOURS: int = 24

    @property
    def database_url(self) -> str:
        """构造 SQLAlchemy 数据库连接串（密码做 URL 转义，不硬编码）。"""
        password = quote_plus(self.RDS_PASSWORD)
        return (
            f"postgresql+psycopg2://{self.RDS_USER}:{password}"
            f"@{self.RDS_HOST}:{self.RDS_PORT}/{self.RDS_DBNAME}"
        )

    @property
    def redis_url(self) -> str:
        """构造 Redis 连接串（口令做 URL 转义，避免含 # 等特殊字符时被误解析）。"""
        password = quote_plus(self.REDIS_PASSWORD) if self.REDIS_PASSWORD else ""
        auth = f":{password}@" if password else ""
        return f"redis://{auth}{self.REDIS_HOST}:{self.REDIS_PORT}/0"

    @property
    def deepseek_configured(self) -> bool:
        """是否已配置 DeepSeek Key（未配置则服务层直接兜底，不发起外部调用）。"""
        return bool(self.DEEPSEEK_API_KEY.strip())


@lru_cache
def get_settings() -> Settings:
    """返回进程级配置单例。"""
    return Settings()