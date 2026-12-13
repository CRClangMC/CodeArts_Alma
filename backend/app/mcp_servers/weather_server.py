"""天气 MCP 工具服务：stdio + 逐行 JSON-RPC，仅实现 tools/list 与 tools/call。

get_weather 为薄封装：调用天气数据源（OpenWeatherMap），不写业务逻辑；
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
TIMEOUT = 8.0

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


def _get_weather(arguments: dict) -> dict:
    location = (arguments.get("location") or "").strip()
    if not location:
        return {"error": {"code": "LOCATION_REQUIRED", "message": "缺少城市名"}}
    api_key = os.getenv("WEATHER_API_KEY", "")
    if not api_key:
        return {"error": {"code": "WEATHER_API_UNAVAILABLE", "message": "天气服务未配置"}}
    try:
        with httpx.Client(timeout=TIMEOUT) as client:
            resp = client.get(
                API_URL,
                params={"q": location, "appid": api_key, "units": "metric", "lang": "zh_cn"},
            )
            resp.raise_for_status()
            data = resp.json()
    except (httpx.HTTPError, ValueError) as exc:
        logger.warning("天气查询失败：%s", type(exc).__name__)
        return {"error": {"code": "WEATHER_UNAVAILABLE", "message": "天气服务暂不可用"}}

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