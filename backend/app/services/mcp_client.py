"""MCP 客户端：以 stdio 拉起 mcp_servers/* 子进程，按行收发 JSON-RPC。

仅通过 tools/call 调用薄封装工具；设置超时，失败返回结构化错误（不抛栈）。
"""

import json
import logging
import os
import subprocess
import sys
from typing import Any, Dict

logger = logging.getLogger(__name__)

SERVER_FILES = {
    "weather": "weather_server.py",
    "time": "time_server.py",
}
DEFAULT_TIMEOUT = 8.0


def _server_path(server: str) -> str:
    filename = SERVER_FILES.get(server)
    if not filename:
        raise ValueError(f"未知 MCP server: {server}")
    base = os.path.dirname(os.path.abspath(__file__))
    return os.path.abspath(os.path.join(base, "..", "mcp_servers", filename))


def call_tool(
    server: str,
    tool: str,
    args: Dict[str, Any],
    timeout: float = DEFAULT_TIMEOUT,
) -> Dict[str, Any]:
    """拉起 server 子进程，发送一次 tools/call，返回工具结果。"""
    path = _server_path(server)
    request = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "tools/call",
        "params": {"name": tool, "arguments": args or {}},
    }
    try:
        proc = subprocess.run(
            [sys.executable, path],
            input=json.dumps(request) + "\n",
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
        )
    except subprocess.TimeoutExpired:
        logger.warning("MCP %s 调用超时", server)
        return {"error": "timeout"}
    if proc.returncode != 0:
        logger.warning("MCP %s 子进程异常退出：%s", server, proc.returncode)
        return {"error": "process_failed"}
    lines = [ln for ln in proc.stdout.splitlines() if ln.strip()]
    if not lines:
        return {"error": "empty_response"}
    try:
        response = json.loads(lines[-1])
    except json.JSONDecodeError:
        logger.warning("MCP %s 返回非 JSON", server)
        return {"error": "invalid_json"}
    if "error" in response:
        return {"error": response["error"]}
    return response.get("result", {})