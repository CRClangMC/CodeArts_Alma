"""记忆拾忆服务：摘要提炼 + 画像合并（同一事务，空摘要跳过）。"""

import logging
import uuid
from typing import List, Optional

from redis.exceptions import RedisError
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.exceptions import DeepSeekUnavailableError
from app.models.conversation_summary import ConversationSummary
from app.models.user_profile import EmotionalBaseline, UserProfile
from app.services import codearts_client, deepseek_client, rds, redis_client

logger = logging.getLogger(__name__)

_TOPIC_CAP = 10


def _extract_memory(dialog: str) -> dict:
    """优先 CodeArts 编排，未配置或返回空时回落 DeepSeek 摘要提炼。"""
    memory: dict = {}
    if get_settings().CODEARTS_AGENT_ENDPOINT:
        memory = codearts_client.extract_memory(dialog)
    if memory:
        return memory
    try:
        return deepseek_client.extract_memory(dialog)
    except DeepSeekUnavailableError as exc:
        logger.warning("memory.extract 模型不可用：%s", type(exc).__name__)
        return {}


def summarize_and_update(
    db: Session, user_id: uuid.UUID, dialog: str
) -> Optional[str]:
    """提炼摘要并合并画像；摘要为空则跳过写入（spec 5.2.3-1）。"""
    memory = _extract_memory(dialog)
    summary = (memory.get("summary") or "").strip()
    if not summary:
        logger.info("memory.query 空摘要，跳过 user_id=%s", str(user_id))
        return None

    rds.save_conversation_summary(db, user_id, summary)

    patch: dict = {}
    recent_topics = memory.get("recent_topics")
    if isinstance(recent_topics, list) and recent_topics:
        profile = rds.get_user_profile(db, user_id)
        existing = list(profile.recent_topics) if profile and profile.recent_topics else []
        merged = existing + [
            t for t in recent_topics if isinstance(t, str) and t not in existing
        ]
        patch["recent_topics"] = merged[-_TOPIC_CAP:]

    unfinished = memory.get("unfinished_topic")
    if isinstance(unfinished, str) and unfinished.strip():
        patch["unfinished_topic"] = unfinished.strip()[:255]

    baseline = memory.get("emotional_baseline")
    if isinstance(baseline, str) and baseline in {e.value for e in EmotionalBaseline}:
        patch["emotional_baseline"] = EmotionalBaseline(baseline)

    if patch:
        rds.update_user_profile(db, user_id, patch)
    db.commit()
    logger.info("memory.query 摘要已保存 user_id=%s", str(user_id))
    return summary


def get_profile(db: Session, user_id: uuid.UUID) -> Optional[UserProfile]:
    return rds.get_user_profile(db, user_id)


def summarize_in_background(user_id: uuid.UUID, dialog: str) -> None:
    """后台异步提炼摘要与画像，独立会话；失败仅记录日志，不影响主链路。"""
    from app.services.rds import get_session_factory

    session = get_session_factory()()
    try:
        summarize_and_update(session, user_id, dialog)
    except (OSError, RuntimeError, ValueError) as exc:
        logger.warning("后台摘要提炼失败：%s", type(exc).__name__)
    finally:
        session.close()


def list_summaries(
    db: Session, user_id: uuid.UUID, limit: int = 20
) -> List[ConversationSummary]:
    return rds.get_summaries(db, user_id, limit)

def update_profile(db: Session, user_id: uuid.UUID, patch: dict) -> UserProfile:
    """合并更新画像并写脱敏审计（家属协助场景）。"""
    profile = rds.update_user_profile(db, user_id, patch)
    db.commit()
    db.refresh(profile)
    rds.create_audit_log(db, user_id, "profile_update", "profile updated")
    return profile

def archive_conversation(
    db: Session, user_id: uuid.UUID, dialog: str
) -> Optional[str]:
    """归档一轮较长对话：提炼摘要写 RDS，随后清空 Redis 会话上下文。

    摘要为空也清空会话（避免上下文无限增长）；Redis 清理失败只记日志，
    不影响已落库的摘要。
    """
    summary = summarize_and_update(db, user_id, dialog)
    try:
        redis_client.clear_context(user_id)
    except (OSError, RedisError) as exc:
        logger.warning("归档后清空 Redis 会话失败：%s", type(exc).__name__)
    logger.info("memory.archive 已归档 user_id=%s summary_empty=%s", str(user_id), not summary)
    return summary