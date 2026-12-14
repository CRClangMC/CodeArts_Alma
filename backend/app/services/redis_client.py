"""Redis 会话上下文客户端：key 前缀 alma:session:{user_id}，强制 TTL（DFX 4.1/4.2）。

禁止跨 user_id 读取（防串话）；写入必设 TTL 并在读取时续期。
"""

import json
import logging
import uuid
from typing import List

import redis

from app.core.config import get_settings

logger = logging.getLogger(__name__)

_client = None


def get_client() -> "redis.Redis":
    """返回全局 Redis 客户端（懒加载）。

    直接用 host/port/password 构造，避免密码含 # 等特殊字符时 URL 解析出错。
    """
    global _client
    if _client is None:
        settings = get_settings()
        _client = redis.Redis(
            host=settings.REDIS_HOST,
            port=settings.REDIS_PORT,
            password=settings.REDIS_PASSWORD or None,
            decode_responses=True,
        )
    return _client


def _key(user_id: uuid.UUID) -> str:
    return f"alma:session:{user_id}"


def get_context(user_id: uuid.UUID) -> List[dict]:
    """读取会话上下文并按 TTL 续期；解析失败按空处理。"""
    raw = get_client().get(_key(user_id))
    if not raw:
        return []
    try:
        messages = json.loads(raw)
    except json.JSONDecodeError:
        logger.warning("会话上下文解析失败，按空处理")
        return []
    get_client().expire(_key(user_id), get_settings().SESSION_TTL_SECONDS)
    return messages if isinstance(messages, list) else []


def append_message(user_id: uuid.UUID, role: str, content: str) -> None:
    """追加一条会话消息，并刷新 TTL。"""
    messages = get_context(user_id)
    messages.append({"role": role, "content": content})
    ttl = get_settings().SESSION_TTL_SECONDS
    get_client().set(
        _key(user_id), json.dumps(messages, ensure_ascii=False), ex=ttl
    )


def clear_context(user_id: uuid.UUID) -> None:
    """清空该用户会话上下文。"""
    get_client().delete(_key(user_id))

def append_tool_message(user_id: uuid.UUID, tool_name: str, content: str) -> None:
    """追加一条 tool 角色消息（工具执行回执），滚动追加不减 TTL。"""
    messages = get_context(user_id)
    messages.append({"role": "tool", "name": tool_name, "content": content})
    ttl = get_settings().SESSION_TTL_SECONDS
    get_client().set(
        _key(user_id), json.dumps(messages, ensure_ascii=False), ex=ttl
    )

def acquire_cooldown(user_id: uuid.UUID, trigger_type: str, seconds: int) -> bool:
    """获取冷却令牌（键 alma:cooldown:{user}:{type}，NX+EX）。返回 True=新获得（未在冷却）。"""
    key = f"alma:cooldown:{user_id}:{trigger_type}"
    try:
        acquired = get_client().set(key, "1", nx=True, ex=seconds)
        return bool(acquired)
    except (OSError, RuntimeError) as exc:
        logger.warning("cooldown 键操作失败：%s", type(exc).__name__)
        return True


# ---------------- 家属端告警广播 ----------------
def family_channel(elder_user_id) -> str:
    """返回某位老人的家属告警频道名。"""
    return f"alma:family:{elder_user_id}"


def publish_family_alert(elder_user_id, payload: dict) -> None:
    """向家属端广播告警（Redis pub/sub，多 worker 均可达）。失败只记日志。"""
    try:
        get_client().publish(
            family_channel(elder_user_id),
            json.dumps(payload, ensure_ascii=False),
        )
    except (OSError, redis.RedisError) as exc:
        logger.warning("家属告警广播失败：%s", type(exc).__name__)