"""事件服务：工具回执/摔倒/守常触发/心跳/识图审计的业务编排（routes 仅转发）。"""

import logging
import uuid

from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.exceptions import AppError
from app.schemas import event as ev
from app.services import rds, redis_client

logger = logging.getLogger(__name__)

VISION_DIAL = "10086"
# 与 design §2.2.2 / 表 2.3.2 一致：action 仅允许「点击电话图标并拨打 10086」
VISION_ACTIONS = {"点击电话图标并拨打 10086"}


def record_tool_call(db: Session, user_id: uuid.UUID, req: ev.ToolCallEventRequest) -> dict:
    record = rds.save_tool_call_record(
        db, user_id, req.tool_name, req.arguments, req.result_status, req.client_event_id
    )
    return {"tool_call_id": str(record.tool_call_id)}


def record_fall(db: Session, user_id: uuid.UUID, req: ev.FallEventRequest) -> dict:
    event = rds.save_fall_event(
        db, user_id, req.detected_at, req.accel_peak, req.gyro_peak,
        req.status, req.triggered_emergency,
    )
    if req.triggered_emergency:
        # 联动紧急告警：写脱敏审计（家属通知由守常服务异步外发）
        rds.create_audit_log(db, user_id, "fall_emergency", "疑似摔倒触发急救（脱敏）")
    _alert_family(user_id, "摔倒", "疑似摔倒，请尽快联系老人确认")
    return {"fall_event_id": str(event.fall_event_id)}


def record_trigger(
    db: Session, user_id: uuid.UUID, req: ev.ShouchangTriggerRequest
) -> dict:
    created, event = rds.upsert_shouchang_trigger(
        db, user_id, req.trigger_type, req.source, req.detected_at,
        req.notified_family, req.cooldown_until,
    )
    if created:
        _alert_family(
            user_id,
            str(req.trigger_type),
            f"老人发出「{req.trigger_type}」信号，请及时关心",
        )
    return {"deduplicated": not created, "trigger_event_id": str(event.trigger_event_id)}


def _alert_family(user_id: uuid.UUID, signal: str, message: str) -> None:
    """向家属端 WebSocket 广播高优告警（失败只记日志，不影响落库）。"""
    from datetime import datetime, timezone

    redis_client.publish_family_alert(
        user_id,
        {
            "type": "alert",
            "elder_id": str(user_id),
            "signal": signal,
            "message": message,
            "priority": "high",
            "created_at": datetime.now(timezone.utc).isoformat(),
        },
    )


def record_heartbeat(
    db: Session, user_id: uuid.UUID, req: ev.HeartbeatRequest
) -> dict:
    rds.upsert_device_heartbeat(db, user_id, req.last_interaction_at, req.device_id)
    return {"ok": True}


def get_heartbeat_status(db: Session, user_id: uuid.UUID) -> dict:
    settings = get_settings()
    heartbeat, hours = rds.get_heartbeat_status(db, user_id)
    need_alert = hours is not None and hours > settings.HEARTBEAT_ALERT_HOURS
    return {
        "need_alert": need_alert,
        "hours_since": hours,
        "last_interaction_at": heartbeat.last_interaction_at if heartbeat else None,
    }


def record_vision_tap(
    db: Session, user_id: uuid.UUID, req: ev.VisionTapAuditRequest
) -> dict:
    # 安全白名单：仅允许拨 10086 且动作属于白名单，否则 400 拒绝并留审计
    if req.dial_number != VISION_DIAL or req.action not in VISION_ACTIONS:
        rds.create_audit_log(db, user_id, "vision_tap_rejected", "识图目标非白名单（脱敏）")
        raise AppError("VISION_TAP_REJECTED", "识图操作不符合安全规则", 400)
    audit = rds.save_vision_tap_audit(
        db, user_id, req.trigger_at, req.target_screen, req.recognized_element,
        req.confidence, req.action, req.dial_number, req.result_status,
        req.interrupted_by_user, req.screenshot_ref,
    )
    return {"audit_id": str(audit.audit_id)}