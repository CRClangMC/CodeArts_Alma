"""家属端 WebSocket：订阅已绑定老人的告警频道，跨 worker 经 Redis pub/sub 分发。

鉴权走 query `token`（浏览器/原生 WS 无法自定义头）；无效令牌在握手阶段被拒绝
（未 accept 前无法发送 WS 关闭码，Starlette 实际以 HTTP 403 拒绝，4401 仅在已连接时生效）。
"""

import asyncio
import logging

from fastapi import APIRouter, Query, WebSocket, WebSocketDisconnect

from app.core.config import get_settings
from app.core.security import decode_access_token
from app.services import rds, redis_client

logger = logging.getLogger(__name__)

router = APIRouter(tags=["family-ws"])

_POLL_TIMEOUT_SECONDS = 15.0


@router.websocket("/ws/family")
async def family_alerts(
    websocket: WebSocket, token: str = Query(default="")
) -> None:
    """家属告警通道：ready → alert* → 15s ping 保活。"""
    try:
        family_user_id = decode_access_token(token, get_settings())
    except Exception:
        await websocket.close(code=4401)
        return

    await websocket.accept()
    session = rds.get_session_factory()()
    try:
        elders = rds.list_bound_elders(session, family_user_id)
    finally:
        session.close()

    if not elders:
        await websocket.send_json({"type": "no_binding"})
        await websocket.close()
        return

    channels = [redis_client.family_channel(item["elder_id"]) for item in elders]
    pubsub = redis_client.get_client().pubsub()
    try:
        pubsub.subscribe(*channels)
        await websocket.send_json({"type": "ready", "elders": elders})
        while True:
            message = await asyncio.to_thread(
                pubsub.get_message, timeout=_POLL_TIMEOUT_SECONDS
            )
            if message and message.get("type") == "message":
                await websocket.send_text(message["data"])
            else:
                await websocket.send_json({"type": "ping"})
    except WebSocketDisconnect:
        logger.info("family.ws 家属断开 user=%s", str(family_user_id))
    except Exception as exc:
        logger.warning("family.ws 推送异常：%s", type(exc).__name__)
    finally:
        try:
            pubsub.close()
        except Exception:
            logger.warning("family.ws pubsub 关闭失败（忽略）")