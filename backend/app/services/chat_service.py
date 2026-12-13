"""陪伴对话服务：读会话 + 画像 → 编排生成 → 安全后置校验 → 回写会话（spec 5.1）。"""

import logging
import uuid
from typing import List

from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.exceptions import ChatEmptyError
from app.schemas.chat import ChatMessageReply
from app.services import codearts_client, rds, redis_client

logger = logging.getLogger(__name__)

_MEDICAL_KEYWORDS = ("诊断", "开药", "吃什么药", "这个病", "剂量", "是不是得")
_FINANCE_KEYWORDS = ("转账", "汇款", "投资", "理财", "买股票", "打钱")
_SAFE_MEDICAL = "这事儿我可不敢乱说，身体不舒服最好让家人陪您去医院，让大夫看看最稳妥。"
_SAFE_FINANCE = "钱的事儿要格外当心，我不帮您做决定，建议和家里人商量商量。"


def _post_guard(text: str) -> str:
    """后置安全规则校验：命中医疗 / 金融内容则替换为关怀性引导。"""
    if any(keyword in text for keyword in _MEDICAL_KEYWORDS):
        return _SAFE_MEDICAL
    if any(keyword in text for keyword in _FINANCE_KEYWORDS):
        return _SAFE_FINANCE
    return text


def handle_message(
    db: Session, user_id: uuid.UUID, content: str, settings: Settings
) -> ChatMessageReply:
    """受理一条用户消息并返回知叙回应。"""
    content = (content or "").strip()
    if not content:
        raise ChatEmptyError()

    profile = None
    context: List[dict] = []
    try:
        profile = rds.get_user_profile(db, user_id)
        context = redis_client.get_context(user_id)
    except (OSError, RuntimeError) as exc:
        logger.warning("读取历史记忆失败，降级为无历史模式：%s", type(exc).__name__)

    profile_hint = {}
    if profile is not None:
        profile_hint = {
            "preferred_name": profile.preferred_name,
            "unfinished_topic": profile.unfinished_topic,
        }

    reply_text = codearts_client.generate_reply(context, content, profile_hint)
    reply_text = _post_guard(reply_text)

    try:
        redis_client.append_message(user_id, "user", content)
        redis_client.append_message(user_id, "assistant", reply_text)
    except (OSError, RuntimeError) as exc:
        logger.warning("会话写入失败：%s", type(exc).__name__)

    trace_id = uuid.uuid4().hex
    logger.info("chat.entry user_id=%s trace_id=%s", str(user_id), trace_id)
    return ChatMessageReply(
        reply_text=reply_text, reply_voice_hint="normal", trace_id=trace_id
    )