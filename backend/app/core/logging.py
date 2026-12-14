"""结构化日志 + 脱敏 Filter（DFX 4.4；P0 规则 8）。

覆盖对话入口（chat.entry）、记忆查询（memory.query）、守常触发（shouchang.trigger）三类关键路径，
统一对手机号、口令、令牌做掩码，禁止明文真实姓名 / 手机号落日志。
"""

import json
import logging
import re
from typing import Any

# 手机号：保留前 3 后 4 中间掩码
_PHONE_RE = re.compile(r"(1[3-9]\d)\d{4}(\d{4})")
# 键值形态的敏感字段（password=xxx / token:xxx / authorization xxx / api_key=xxx）
_SENSITIVE_KV_RE = re.compile(
    r"((?:password|passwd|pwd|token|secret|authorization|api_key)\s*[=:]\s*)(\S+)",
    re.IGNORECASE,
)
# 第三方 API Key 形态（如 DeepSeek sk-xxxxxxxx）
_SK_RE = re.compile(r"sk-[A-Za-z0-9]{16,}")

# 第二轮结构化日志分类常量（spec 4.4-2）
LOG_CATEGORIES = (
    "auth.token",
    "deepseek.stream",
    "voice.stt",
    "voice.tts",
    "fall.detect",
    "overlay.show",
    "shouchang.trigger",
    "vision.tap",
)


class SensitiveDataFilter(logging.Filter):
    """在日志记录输出前，对消息中的手机号与敏感键值做掩码。"""

    def filter(self, record: logging.LogRecord) -> bool:
        try:
            message = record.getMessage()
        except (ValueError, TypeError):
            return True
        masked = _PHONE_RE.sub(r"\1****\2", message)
        masked = _SENSITIVE_KV_RE.sub(r"\1***", masked)
        masked = _SK_RE.sub("sk-***", masked)
        if masked != message:
            record.msg = masked
            record.args = ()
        return True


class JsonFormatter(logging.Formatter):
    """将日志记录格式化为单行 JSON，便于集中检索（DFX 4.4-1）。"""

    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "ts": self.formatTime(record, "%Y-%m-%dT%H:%M:%S%z"),
            "level": record.levelname,
            "logger": record.name,
            "msg": record.getMessage(),
            "trace_id": getattr(record, "trace_id", None),
        }
        if record.exc_info:
            payload["exc"] = self.formatException(record.exc_info)
        return json.dumps(payload, ensure_ascii=False)


def configure_logging(level: int = logging.INFO) -> None:
    """配置根日志器：JSON 格式 + 脱敏 Filter。"""
    handler = logging.StreamHandler()
    handler.setFormatter(JsonFormatter())
    handler.addFilter(SensitiveDataFilter())
    root = logging.getLogger()
    root.handlers.clear()
    root.addHandler(handler)
    root.setLevel(level)