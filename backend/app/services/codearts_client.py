"""CodeArts 编排客户端：唯一模型调用出口（P0 规则 7）。

内置连接 / 读取超时与失败兜底，失败仅记录日志并返回兜底话术，不暴露技术错误（P0 规则 6）。
"""

import logging
from typing import Any, Dict, List, Optional

import httpx

from app.core.config import get_settings
from app.models.shouchang_notification import SignalType

logger = logging.getLogger(__name__)

REPLY_FALLBACK = "知叙有点走神，稍等我们再聊"
CARE_FALLBACK = "您好呀，最近一切都好吗？我一直挂念着您。"
CARE_TEMPLATES = {
    SignalType.INACTIVE_LONG: "好久没和您聊天了，我一直惦记着您，有空咱们说说话吧。",
    SignalType.ABNORMAL_SCHEDULE: "最近作息还好吗？记得按时休息，照顾好自己。",
    SignalType.HOLIDAY: "今天是特别的日子，愿您开心顺遂，我一直陪着您。",
    SignalType.EMOTION_FLUCTUATION: "感觉您这两天心情有些起伏，别担心，我在这儿陪着您。",
}


def _post(payload: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """向 CodeArts 编排接口发起一次请求；超时 / 失败返回 None（不抛栈）。"""
    settings = get_settings()
    if not settings.CODEARTS_AGENT_ENDPOINT:
        logger.warning("CODEARTS_AGENT_ENDPOINT 未配置，使用兜底")
        return None
    headers: Dict[str, str] = {}
    if settings.CODEARTS_AGENT_TOKEN:
        headers["Authorization"] = f"Bearer {settings.CODEARTS_AGENT_TOKEN}"
    try:
        with httpx.Client(timeout=settings.CODEARTS_TIMEOUT_SECONDS) as client:
            resp = client.post(
                settings.CODEARTS_AGENT_ENDPOINT, json=payload, headers=headers
            )
            resp.raise_for_status()
            return resp.json()
    except (httpx.HTTPError, ValueError) as exc:
        logger.warning("CodeArts 编排调用失败：%s", type(exc).__name__)
        return None


def generate_reply(
    context: List[Dict[str, str]],
    user_message: str,
    profile_hint: Optional[Dict[str, Any]] = None,
) -> str:
    """生成陪伴对话回应。"""
    payload = {
        "action": "generate_reply",
        "context": context,
        "message": user_message,
        "profile": profile_hint or {},
    }
    data = _post(payload)
    if data and isinstance(data.get("reply_text"), str) and data["reply_text"].strip():
        return data["reply_text"]
    return REPLY_FALLBACK


def extract_memory(dialog: str) -> Dict[str, Any]:
    """提炼记忆摘要与画像更新建议；失败返回空 dict（跳过写入）。"""
    data = _post({"action": "extract_memory", "dialog": dialog})
    if data and isinstance(data.get("memory"), dict):
        return data["memory"]
    return {}


def generate_care_message(
    signal_type: SignalType, profile: Optional[Dict[str, Any]] = None
) -> str:
    """生成守常关怀话术；失败使用预置温和模板兜底。"""
    payload = {
        "action": "generate_care_message",
        "signal_type": signal_type.value,
        "profile": profile or {},
    }
    data = _post(payload)
    if data and isinstance(data.get("care_text"), str) and data["care_text"].strip():
        return data["care_text"]
    return CARE_TEMPLATES.get(signal_type, CARE_FALLBACK)