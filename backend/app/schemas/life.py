"""生活助手契约（spec 5.4）。"""

from typing import Optional

from pydantic import BaseModel


class WeatherRequest(BaseModel):
    """天气查询请求，location 可缺省（缺省用常用地点）。"""

    location: Optional[str] = None


class WeatherRaw(BaseModel):
    """结构化天气数据。"""

    temperature: Optional[str] = None
    condition: Optional[str] = None
    humidity: Optional[str] = None
    wind: Optional[str] = None
    location: Optional[str] = None


class WeatherReply(BaseModel):
    """天气口语化播报。"""

    speech_text: str
    raw: Optional[WeatherRaw] = None


class TimeRequest(BaseModel):
    """时间查询无入参。"""


class TimeReply(BaseModel):
    """时间口语化播报。"""

    speech_text: str
    iso_datetime: Optional[str] = None
    weekday: Optional[str] = None
    date_text: Optional[str] = None