"""陪伴对话服务：读会话 + 画像 → 编排生成 → 安全后置校验 → 回写会话（spec 5.1）。"""

import json
import logging
import uuid
from datetime import datetime, timedelta, timezone
from typing import List, Optional

from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.exceptions import ChatEmptyError, DeepSeekUnavailableError
from app.schemas.chat import ChatMessageReply
from app.services import codearts_client, deepseek_client, memory_service, rds, redis_client

logger = logging.getLogger(__name__)

_MEDICAL_KEYWORDS = ("诊断", "开药", "吃什么药", "这个病", "剂量", "是不是得")
_FINANCE_KEYWORDS = ("转账", "汇款", "投资", "理财", "买股票", "打钱")
_SAFE_MEDICAL = "这事儿我可不敢乱说，身体不舒服最好让家人陪您去医院，让大夫看看最稳妥。"
_SAFE_FINANCE = "钱的事儿要格外当心，我不帮您做决定，建议和家里人商量商量。"

_BEIJING_TZ = timezone(timedelta(hours=8))
_WEEKDAYS = ("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

# 工具使用守则：只在此处描述行为约束，不硬编码任何工具 schema（schema 仍由客户端透传）。
_TOOL_RULES = (
    "你能调用本地工具帮用户办事。当用户意图对应某个工具时（设闹钟、买菜清单、吃药提醒、"
    "日程、打开应用、记备忘、查天气等），必须调用对应工具，不能只用口语答应。"
    "用户询问现在几点、今天几号、星期几时，必须调用 get_current_time 获取准确时间，不要猜测。"
    "时间一律换算成 24 小时制 HH:mm（如「明早七点」→07:00，「下午三点」→15:00）。"
    "缺必填参数时先温和追问，不要臆造。工具结果返回前，不要说「已经办好了」。"
)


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


def _sse(event: str, data: dict) -> str:
    """拼装一帧 SSE 文本。"""
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


def _normalize_tool_calls(raw: List[dict]) -> List[dict]:
    """兼容两种入参：OpenAI 嵌套 {id,function:{name,arguments}} 与扁平 {id,name,arguments}。"""
    normalized: List[dict] = []
    for idx, call in enumerate(raw or []):
        call = call or {}
        fn = call.get("function") or {}
        name = fn.get("name") or call.get("name") or ""
        arguments = fn.get("arguments") or call.get("arguments") or "{}"
        normalized.append(
            {
                "id": call.get("id") or f"call_{idx}",
                "type": "function",
                "function": {"name": name, "arguments": arguments},
            }
        )
    return normalized


def _safe_append(
    user_id: uuid.UUID,
    user_text: str,
    assistant_text: str,
    skip_user: bool = False,
) -> None:
    """流式结束后把本回合写入 Redis 会话（失败仅记录日志，不掩盖）。

    `skip_user=True` 用于工具二次续写：同一句用户话已在本回合首轮写入，避免重复。
    """
    try:
        if not skip_user:
            redis_client.append_message(user_id, "user", user_text)
        if assistant_text:
            redis_client.append_message(user_id, "assistant", assistant_text)
    except (OSError, RuntimeError) as exc:
        logger.warning("流式会话写入失败：%s", type(exc).__name__)


async def handle_stream(
    db: Session,
    user_id: uuid.UUID,
    content: str,
    settings: Settings,
    tools=None,
    tool_result: Optional[str] = None,
    tool_calls: Optional[List[dict]] = None,
    task_id: Optional[str] = None,
    background_tasks=None,
):
    """流式对话主流程：产出 SSE 帧（delta / tool_call / done / error）。

    `tools` 为客户端 ToolRegistry 维护的声明，原样透传（不硬编码 schema）。
    `tool_result` 为本轮本地工具执行结果，拼入 system 提示供模型自然接话。
    `task_id` 仅用于日志关联，不参与任何轮次/完成判断（P0 规则 7）。
    """
    content = (content or "").strip()
    trace_id = uuid.uuid4().hex
    if not content:
        yield _sse("error", {"message": "没听清，您再说一遍好吗？", "trace_id": trace_id})
        return

    profile = None
    context: List[dict] = []
    try:
        profile = rds.get_user_profile(db, user_id)
        context = redis_client.get_context(user_id) or []
    except (OSError, RuntimeError) as exc:
        logger.warning("流式读取历史失败，降级：%s", type(exc).__name__)

    now = datetime.now(_BEIJING_TZ)
    system_hint = (
        "你是知叙，温和耐心地陪伴老人，回答简短、口语化、适合语音播报。"
        f"当前时间是{now.strftime('%Y年%m月%d日')} {_WEEKDAYS[now.weekday()]} "
        f"{now.strftime('%H:%M')}。"
    )
    if profile is not None and profile.preferred_name:
        system_hint += f" 请称用户为「{profile.preferred_name}」。"
    if tools:
        system_hint += " " + _TOOL_RULES
    if tool_result and not tool_calls:
        # 兼容旧客户端：只回传结果、没有结构化 tool_calls 时，退化为提示注入
        system_hint += f" 本轮本地工具已执行，结果：{tool_result}。请据此自然回应，不要重复操作。"
    messages = [{"role": "system", "content": system_hint}]
    messages.extend(context)
    messages.append({"role": "user", "content": content})
    if tool_calls and tool_result:
        # 标准 tool 协议：assistant(tool_calls) → tool(结果)，抑制模型重复调用
        normalized = _normalize_tool_calls(tool_calls)
        messages.append({"role": "assistant", "content": None, "tool_calls": normalized})
        for call in normalized:
            messages.append(
                {"role": "tool", "tool_call_id": call["id"], "content": tool_result}
            )

    parts: List[str] = []

    try:
        async for ev in deepseek_client.stream_chat(messages, tools or [], trace_id):
            if ev["type"] == "delta":
                parts.append(ev["delta"])
                yield _sse("delta", {"delta": ev["delta"], "trace_id": trace_id})
            elif ev["type"] == "tool_calls":

                yield _sse(
                    "tool_call", {"tool_calls": ev["tool_calls"], "trace_id": trace_id}
                )
    except DeepSeekUnavailableError:
        _safe_append(
            user_id, content, "".join(parts), skip_user=bool(tool_result)
        )
        yield _sse(
            "error", {"message": "知叙有点走神，稍等我们再聊", "trace_id": trace_id}
        )
        return

    assistant_text = "".join(parts)

    _safe_append(user_id, content, assistant_text, skip_user=bool(tool_result))
    if background_tasks is not None and assistant_text:
        dialog = f"用户：{content}\n知叙：{assistant_text}"
        background_tasks.add_task(
            memory_service.summarize_in_background, user_id, dialog
        )
    logger.info(
        "deepseek.stream done user_id=%s trace_id=%s task_id=%s",
        str(user_id),
        trace_id,
        task_id,
    )
    yield _sse("done", {"trace_id": trace_id})