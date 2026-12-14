"""时间 MCP 工具服务：stdio + 逐行 JSON-RPC，仅实现 tools/list 与 tools/call。

get_current_time / get_holiday 为薄封装，基于本地可信时间；异常返回结构化错误（不抛栈）。
"""

import json
import sys
from datetime import date, datetime, timedelta, timezone

logging_level = "INFO"
WEEKDAYS = ["星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"]
BEIJING_TZ = timezone(timedelta(hours=8))
HOLIDAYS = {
    "01-01": "元旦",
    "05-01": "劳动节",
    "10-01": "国庆节",
}

TOOLS = [
    {
        "name": "get_current_time",
        "description": "查询当前日期与时间",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "get_holiday",
        "description": "查询某天是否为节假日",
        "inputSchema": {
            "type": "object",
            "properties": {
                "date": {"type": "string", "description": "YYYY-MM-DD，缺省今天"}
            },
        },
    },
]


def _get_current_time(arguments: dict) -> dict:
    now = datetime.now(BEIJING_TZ)
    return {
        "iso_datetime": now.isoformat(),
        "weekday": WEEKDAYS[now.weekday()],
        "date_text": now.strftime("%Y年%m月%d日"),
    }


def _get_holiday(arguments: dict) -> dict:
    raw = (arguments.get("date") or "").strip()
    if raw:
        try:
            target = datetime.strptime(raw, "%Y-%m-%d").date()
        except ValueError:
            return {"error": {"code": "INVALID_DATE", "message": "日期格式应为 YYYY-MM-DD"}}
    else:
        target = date.today()
    name = HOLIDAYS.get(target.strftime("%m-%d"))
    return {"is_holiday": name is not None, "holiday_name": name or ""}


TOOL_HANDLERS = {
    "get_current_time": _get_current_time,
    "get_holiday": _get_holiday,
}


def _handle(request: dict) -> dict:
    method = request.get("method")
    req_id = request.get("id")
    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS}}
    if method == "tools/call":
        params = request.get("params") or {}
        name = params.get("name")
        handler = TOOL_HANDLERS.get(name)
        if handler is None:
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "error": {"code": -32601, "message": f"未知工具: {name}"},
            }
        result = handler(params.get("arguments") or {})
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