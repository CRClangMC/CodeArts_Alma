"""天气 MCP 工具服务：stdio + 逐行 JSON-RPC，仅实现 tools/list 与 tools/call。

get_weather 为薄封装：配置 WEATHER_API_KEY 时优先查询 OpenWeatherMap（OpenWeatherMap），
未配置或不可用时回退 Open-Meteo（免密钥，经 geocoding 将城市名解析为经纬度）。
数据源缺配置 / 超时 / 失败均返回结构化错误（不抛栈），由上层 life_service 转口语兜底。
"""

import json
import logging
import os
import sys

import httpx

logging.basicConfig(level=logging.INFO, stream=sys.stderr)
logger = logging.getLogger("mcp.weather")

API_URL = "https://api.openweathermap.org/data/2.5/weather"
GEO_URL = "https://geocoding-api.open-meteo.com/v1/search"
FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
TIMEOUT = 3.0
OPENWEATHER_TIMEOUT = 2.0

# Open-Meteo 返回 WMO 天气现象代码，映射为老人能听懂的中文描述。
WMO_DESCRIPTIONS = {
    0: "晴",
    1: "晴间多云",
    2: "多云",
    3: "阴",
    45: "雾",
    48: "雾气",
    51: "小毛毛雨",
    53: "毛毛雨",
    55: "大毛毛雨",
    56: "冻毛毛雨",
    57: "冻毛毛雨",
    61: "小雨",
    63: "中雨",
    65: "大雨",
    66: "冻雨",
    67: "冻雨",
    71: "小雪",
    73: "中雪",
    75: "大雪",
    77: "雪粒",
    80: "阵雨",
    81: "阵雨",
    82: "强阵雨",
    85: "阵雪",
    86: "强阵雪",
    95: "雷阵雨",
    96: "雷阵雨伴冰雹",
    99: "雷阵雨伴冰雹",
}

TOOLS = [
    {
        "name": "get_weather",
        "description": "查询指定城市的实时天气",
        "inputSchema": {
            "type": "object",
            "properties": {"location": {"type": "string", "description": "城市名"}},
            "required": ["location"],
        },
    }
]


def _get_weather_openweather(location: str, api_key: str) -> dict:
    """OpenWeatherMap 数据源；成功返回天气字典，失败返回空字典由调用方回退。"""
    params = {"q": location, "appid": api_key, "units": "metric", "lang": "zh_cn"}
    try:
        with httpx.Client(timeout=OPENWEATHER_TIMEOUT, trust_env=False) as client:
            resp = client.get(API_URL, params=params)
            resp.raise_for_status()
            data = resp.json()
    except (httpx.HTTPError, ValueError) as exc:
        logger.warning("OpenWeatherMap 查询失败：%s", type(exc).__name__)
        return {}

    main = data.get("main", {})
    weather = (data.get("weather") or [{}])[0]
    wind = data.get("wind", {})
    temp = main.get("temp")
    humidity = main.get("humidity")
    speed = wind.get("speed")
    return {
        "location": location,
        "temperature": f"{temp}℃" if temp is not None else None,
        "condition": weather.get("description"),
        "humidity": f"{humidity}%" if humidity is not None else None,
        "wind": f"{speed}米/秒" if speed is not None else None,
    }


def _get_weather_open_meteo(location: str) -> dict:
    """Open-Meteo 免密钥数据源（geocoding + current 天气）；失败/未找到返回结构化结果。"""
    try:
        with httpx.Client(timeout=TIMEOUT, trust_env=False) as client:
            geo_resp = client.get(
                GEO_URL, params={"name": location, "count": 1, "language": "zh"}
            )
            geo_resp.raise_for_status()
            places = geo_resp.json().get("results") or []
            if not places:
                return {"error": {"code": "LOCATION_NOT_FOUND", "message": "找不到这个城市"}}
            place = places[0]
            resp = client.get(
                FORECAST_URL,
                params={
                    "latitude": place.get("latitude"),
                    "longitude": place.get("longitude"),
                    "current": "temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m",
                    "timezone": "auto",
                },
            )
            resp.raise_for_status()
            current = resp.json().get("current") or {}
    except (httpx.HTTPError, KeyError, ValueError) as exc:
        logger.warning("Open-Meteo 查询失败：%s", type(exc).__name__)
        return {}

    temp = current.get("temperature_2m")
    humidity = current.get("relative_humidity_2m")
    wind = current.get("wind_speed_10m")
    code = current.get("weather_code")
    return {
        "location": place.get("name") or location,
        "temperature": f"{round(temp)}℃" if temp is not None else None,
        "condition": WMO_DESCRIPTIONS.get(code) if code is not None else None,
        "humidity": f"{round(humidity)}%" if humidity is not None else None,
        "wind": f"{wind / 3.6:.1f}米/秒" if wind is not None else None,
    }


def _get_weather(arguments: dict) -> dict:
    location = (arguments.get("location") or "").strip()
    if not location:
        return {"error": {"code": "LOCATION_REQUIRED", "message": "缺少城市名"}}
    api_key = os.getenv("WEATHER_API_KEY", "")
    if api_key:
        result = _get_weather_openweather(location, api_key)
        if result:
            return result
    result = _get_weather_open_meteo(location)
    if result:
        return result
    return {"error": {"code": "WEATHER_UNAVAILABLE", "message": "天气服务暂不可用"}}


def _handle(request: dict) -> dict:
    method = request.get("method")
    req_id = request.get("id")
    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS}}
    if method == "tools/call":
        params = request.get("params") or {}
        name = params.get("name")
        if name != "get_weather":
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "error": {"code": -32601, "message": f"未知工具: {name}"},
            }
        result = _get_weather(params.get("arguments") or {})
        if "error" in result:
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "result": {"isError": True, "error": result["error"]},
            }
        content = [{"type": "text", "text": json.dumps(result, ensure_ascii=False)}]
        return {"jsonrpc": "2.0", "id": req_id, "result": {"content": content, **result}}
    return {
        "jsonrpc": "2.0",
        "id": req_id,
        "error": {"code": -32601, "message": f"未知方法: {method}"},
    }


def main() -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if hasattr(sys.stdin, "reconfigure"):
        sys.stdin.reconfigure(encoding="utf-8")
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            request = json.loads(line)
        except json.JSONDecodeError:
            response = {
                "jsonrpc": "2.0",
                "id": None,
                "error": {"code": -32700, "message": "解析错误"},
            }
        else:
            response = _handle(request)
        sys.stdout.write(json.dumps(response, ensure_ascii=False) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()