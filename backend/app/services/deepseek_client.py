"""DeepSeek 推理客户端：OpenAI 兼容 `/chat/completions` 的流式封装（唯一模型出口）。

安全红线（P0 规则 1/7/8）：
- `DEEPSEEK_API_KEY` 仅从后端 `.env` 读取，`Authorization` 仅在 `_headers()` 内部构造，绝不写日志。
- `tools` 声明严格透传，不在此硬编码任何工具 schema 或编排策略（编排外置 Skill/Rule）。
- 超时/断网/上游错误统一抛 `DeepSeekUnavailableError`，不无限重试（P0 规则 6）。
"""

import json
import logging
import time
from typing import Any, AsyncGenerator, Dict, List, Optional

import httpx

from app.core.config import get_settings
from app.core.exceptions import DeepSeekUnavailableError

logger = logging.getLogger(__name__)

_SUMMARY_SYSTEM = (
    "你是对话摘要助手。请从下面一轮老人对话中提炼要点，只输出一个 JSON 对象，不要输出解释或代码块标记。"
    '格式：{"summary":"一句话中文摘要，客观温和，不要包含姓名、电话、地址等隐私信息",'
    '"recent_topics":["不超过 3 个话题短语"],'
    '"unfinished_topic":"未完成的话题，没有则为空字符串",'
    '"emotional_baseline":"从 calm、cheerful、low、anxious 中选一个"}。'
    "信息太少无法概括时，summary 返回空字符串。"
)


def _headers() -> Dict[str, str]:
    """构造请求头（返回后不写日志；Key 仅在此处拼装）。"""
    settings = get_settings()
    return {
        "Authorization": f"Bearer {settings.DEEPSEEK_API_KEY}",
        "Content-Type": "application/json",
    }


async def stream_chat(
    messages: List[Dict[str, Any]],
    tools: Optional[List[Dict[str, Any]]] = None,
    trace_id: Optional[str] = None,
) -> AsyncGenerator[Dict[str, Any], None]:
    """流式对话：逐帧产出 {"type":"delta","delta":str} 或 {"type":"tool_calls","tool_calls":list}。

    异常统一抛 `DeepSeekUnavailableError`（由上层转温和兜底）。
    """
    settings = get_settings()
    if not settings.deepseek_configured:
        # Key 未配置：短路，不发起任何外呼
        raise DeepSeekUnavailableError()

    payload: Dict[str, Any] = {
        "model": settings.DEEPSEEK_MODEL,
        "messages": messages,
        "stream": True,
    }
    if tools:
        payload["tools"] = tools  # 原样透传，不硬编码编排

    url = settings.DEEPSEEK_BASE_URL.rstrip("/") + "/chat/completions"
    timeout = httpx.Timeout(settings.DEEPSEEK_TIMEOUT_SECONDS)
    started = time.perf_counter()
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            async with client.stream(
                "POST", url, headers=_headers(), json=payload
            ) as response:
                if response.status_code >= 400:
                    logger.warning(
                        "deepseek.stream http_%s trace_id=%s",
                        response.status_code,
                        trace_id,
                    )
                    raise DeepSeekUnavailableError()
                async for line in response.aiter_lines():
                    line = line.strip()
                    if not line or line.startswith(":"):
                        continue
                    if not line.startswith("data:"):
                        continue
                    data = line[len("data:"):].strip()
                    if data == "[DONE]":
                        break
                    try:
                        chunk = json.loads(data)
                    except json.JSONDecodeError:
                        logger.warning("deepseek.stream bad_frame trace_id=%s", trace_id)
                        break
                    choices = chunk.get("choices") or [{}]
                    delta = choices[0].get("delta") or {}
                    tool_calls = delta.get("tool_calls")
                    if tool_calls:
                        yield {"type": "tool_calls", "tool_calls": tool_calls}
                    content = delta.get("content")
                    if content:
                        yield {"type": "delta", "delta": content}
    except httpx.TimeoutException as exc:
        logger.warning("deepseek.stream timeout trace_id=%s", trace_id)
        raise DeepSeekUnavailableError() from exc
    except httpx.HTTPError as exc:
        logger.warning("deepseek.stream http_error trace_id=%s", trace_id)
        raise DeepSeekUnavailableError() from exc
    finally:
        elapsed_ms = (time.perf_counter() - started) * 1000
        logger.info(
            "deepseek.stream done trace_id=%s elapsed_ms=%.0f", trace_id, elapsed_ms
        )

def _parse_memory_json(raw: str) -> Optional[Dict[str, Any]]:
    """解析摘要 JSON；兼容 ```json 代码块包裹，无法解析返回 None。"""
    text = (raw or "").strip()
    if text.startswith("```"):
        lines = text.splitlines()[1:]
        if lines and lines[-1].strip().startswith("```"):
            lines = lines[:-1]
        text = "\n".join(lines).strip()
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        parsed = json.loads(text[start : end + 1])
    except json.JSONDecodeError:
        return None
    return parsed if isinstance(parsed, dict) else None


def extract_memory(dialog: str) -> Dict[str, Any]:
    """非流式提炼对话摘要与画像线索；失败抛 `DeepSeekUnavailableError`（由上层兜底）。

    日志仅记录耗时/状态，绝不输出对话原文、摘要内容或密钥。
    """
    settings = get_settings()
    if not settings.deepseek_configured:
        raise DeepSeekUnavailableError()

    payload: Dict[str, Any] = {
        "model": settings.DEEPSEEK_MODEL,
        "messages": [
            {"role": "system", "content": _SUMMARY_SYSTEM},
            {"role": "user", "content": dialog},
        ],
        "stream": False,
        "response_format": {"type": "json_object"},
    }
    url = settings.DEEPSEEK_BASE_URL.rstrip("/") + "/chat/completions"
    timeout = httpx.Timeout(settings.DEEPSEEK_TIMEOUT_SECONDS)
    started = time.perf_counter()
    try:
        with httpx.Client(timeout=timeout) as client:
            response = client.post(url, headers=_headers(), json=payload)
        if response.status_code >= 400:
            logger.warning("deepseek.memory http_%s", response.status_code)
            raise DeepSeekUnavailableError()
        data = response.json()
    except httpx.TimeoutException as exc:
        logger.warning("deepseek.memory timeout")
        raise DeepSeekUnavailableError() from exc
    except httpx.HTTPError as exc:
        logger.warning("deepseek.memory http_error")
        raise DeepSeekUnavailableError() from exc
    except ValueError as exc:
        logger.warning("deepseek.memory bad_response")
        raise DeepSeekUnavailableError() from exc
    finally:
        elapsed_ms = (time.perf_counter() - started) * 1000
        logger.info("deepseek.memory finished elapsed_ms=%.0f", elapsed_ms)

    try:
        content = data["choices"][0]["message"]["content"] or ""
    except (KeyError, IndexError, TypeError) as exc:
        logger.warning("deepseek.memory bad_shape")
        raise DeepSeekUnavailableError() from exc
    memory = _parse_memory_json(content)
    if memory is None:
        logger.warning("deepseek.memory unparsable_content")
        raise DeepSeekUnavailableError()
    return memory