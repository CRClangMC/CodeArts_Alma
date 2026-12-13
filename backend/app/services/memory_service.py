"""记忆拾忆服务：摘要提炼 + 画像合并（同一事务，空摘要跳过）。"""

import logging
import uuid
from typing import List, Optional

from sqlalchemy.orm import Session

from app.models.conversation_summary import ConversationSummary
from app.models.user_profile import EmotionalBaseline, UserProfile
from app.services import codearts_client, rds

logger = logging.getLogger(__name__)

_TOPIC_CAP = 10


def summarize_and_update(
    db: Session, user_id: uuid.UUID, dialog: str
) -> Optional[str]:
    """提炼摘要并合并画像；摘要为空则跳过写入（spec 5.2.3-1）。"""
    memory = codearts_client.extract_memory(dialog)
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