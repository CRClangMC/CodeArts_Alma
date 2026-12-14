"""生活助手服务：经 mcp_client 调天气 / 时间工具，转口语化播报（spec 5.4）。"""

import logging
from datetime import datetime, timedelta, timezone
from typing import Optional

from app.core.exceptions import LocationRequiredError, WeatherUnavailableError
from app.schemas.life import TimeReply, WeatherRaw, WeatherReply
from app.services import mcp_client

logger = logging.getLogger(__name__)

_WEEKDAYS = ["一", "二", "三", "四", "五", "六", "日"]
_BEIJING_TZ = timezone(timedelta(hours=8))


def _weather_speech(raw: WeatherRaw) -> str:
    parts = []
    if raw.condition:
        parts.append(f"{raw.location or ''}现在{raw.condition}")
    if raw.temperature:
        parts.append(f"气温{raw.temperature}")
    if raw.humidity:
        parts.append(f"湿度{raw.humidity}")
    if raw.wind:
        parts.append(f"风力{raw.wind}")
    body = "，".join([p for p in parts if p]) or "暂时没有天气数据"
    return f"{body}，出门记得照顾好自己。"


def query_weather(location: Optional[str]) -> WeatherReply:
    """查询天气；缺地点引导用户提供（spec 5.4.3-2），服务不可用给口语兜底。"""
    loc = (location or "").strip()
    if not loc:
        raise LocationRequiredError()
    result = mcp_client.call_tool("weather", "get_weather", {"location": loc})
    if result.get("error"):
        raise WeatherUnavailableError()
    raw = WeatherRaw(
        temperature=result.get("temperature"),
        condition=result.get("condition"),
        humidity=result.get("humidity"),
        wind=result.get("wind"),
        location=result.get("location") or loc,
    )
    return WeatherReply(speech_text=_weather_speech(raw), raw=raw)


def query_time() -> TimeReply:
    """查询当前时间；时间服务异常时以本地可信时间兜底（spec 5.4.3-3）。"""
    result = mcp_client.call_tool("time", "get_current_time", {})
    if result.get("error"):
        now = datetime.now(_BEIJING_TZ)
        weekday = f"星期{_WEEKDAYS[now.weekday()]}"
        return TimeReply(
            speech_text=f"现在是{now.strftime('%Y年%m月%d日 %H点%M分')}，{weekday}。",
            iso_datetime=now.isoformat(),
            weekday=weekday,
            date_text=now.strftime("%Y年%m月%d日"),
        )
    weekday = result.get("weekday")
    date_text = result.get("date_text")
    clock = ""
    iso = result.get("iso_datetime")
    if iso:
        try:
            clock = datetime.fromisoformat(iso).strftime("%H点%M分")
        except ValueError:
            clock = ""
    speech = f"现在是{date_text or ''} {clock}，{weekday or ''}。".strip()
    return TimeReply(
        speech_text=speech,
        iso_datetime=iso,
        weekday=weekday,
        date_text=date_text,
    )