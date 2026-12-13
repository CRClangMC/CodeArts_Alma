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
    """返回全局 Redis 客户端（懒加载）。"""
    global _client
    if _client is None:
        _client = redis.Redis.from_url(
            get_settings().redis_url, decode_responses=True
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