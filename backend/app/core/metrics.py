"""监控指标：调用量 / 失败率 / 时延中间件与快照（DFX 4.4-3）。"""

import time
from collections import defaultdict
from typing import Dict

from fastapi import Request
from starlette.middleware.base import BaseHTTPMiddleware

_metrics: Dict[str, Dict[str, float]] = defaultdict(
    lambda: {"count": 0, "errors": 0, "total_ms": 0.0}
)


class MetricsMiddleware(BaseHTTPMiddleware):
    """记录每个接口的调用量、失败数与累计时延。"""

    async def dispatch(self, request: Request, call_next):
        start = time.perf_counter()
        status_code = 500
        try:
            response = await call_next(request)
            status_code = response.status_code
            return response
        finally:
            elapsed_ms = (time.perf_counter() - start) * 1000
            key = f"{request.method} {request.url.path}"
            entry = _metrics[key]
            entry["count"] += 1
            if status_code >= 400:
                entry["errors"] += 1
            entry["total_ms"] += elapsed_ms


def snapshot() -> Dict[str, Dict[str, float]]:
    """返回聚合后的指标快照。"""
    result: Dict[str, Dict[str, float]] = {}
    for key, entry in _metrics.items():
        count = entry["count"] or 1
        result[key] = {
            "count": entry["count"],
            "errors": entry["errors"],
            "failure_rate": round(entry["errors"] / count, 4),
            "avg_ms": round(entry["total_ms"] / count, 2),
        }
    return result