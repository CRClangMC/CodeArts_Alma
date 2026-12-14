"""家属协同服务：绑定、隐私开关、家属可读概况（脱敏、按授权裁剪）。"""

import logging
import uuid
from typing import List

from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.exceptions import AppError
from app.services import rds

logger = logging.getLogger(__name__)


def _ensure_family_role(db: Session, user_id: uuid.UUID) -> None:
    """FAMILY_STRICT_ROLE 开启时要求调用方为家长账号（默认关闭零影响）。"""
    if not get_settings().FAMILY_STRICT_ROLE:
        return
    user = rds.get_user_by_id(db, user_id)
    role = (user.role if user is not None else None) or "elder"
    if role != "family":
        raise AppError("ROLE_NOT_ALLOWED", "这项功能需要家长账号使用", 403)


def bind_elder(
    db: Session, family_user_id: uuid.UUID, elder_username: str
) -> dict:
    """家属按老人账号用户名绑定；禁止绑定自己，重复绑定幂等。"""
    _ensure_family_role(db, family_user_id)
    elder = rds.get_user_by_username(db, elder_username.strip())
    if elder is None:
        raise AppError("ELDER_NOT_FOUND", "没找到这个账号，您再看看", 404)
    if elder.user_id == family_user_id:
        raise AppError("BIND_SELF", "不能绑定自己的账号", 400)
    binding, created = rds.create_family_binding(
        db, elder.user_id, family_user_id
    )
    logger.info(
        "family.bind elder=%s family=%s created=%s",
        str(elder.user_id),
        str(family_user_id),
        created,
    )
    return {
        "elder_id": str(elder.user_id),
        "elder_username": elder.username,
        "created": created,
    }


def list_elders(db: Session, family_user_id: uuid.UUID) -> List[dict]:
    _ensure_family_role(db, family_user_id)
    return rds.list_bound_elders(db, family_user_id)


def unbind(
    db: Session, family_user_id: uuid.UUID, elder_id: uuid.UUID
) -> dict:
    removed = rds.delete_family_binding(db, elder_id, family_user_id)
    return {"removed": removed > 0}


def get_privacy(db: Session, user_id: uuid.UUID) -> dict:
    setting = rds.get_or_create_privacy(db, user_id)
    return {
        "share_itinerary": bool(setting.share_itinerary),
        "share_summary": bool(setting.share_summary),
    }


def update_privacy(db: Session, user_id: uuid.UUID, patch: dict) -> dict:
    setting = rds.update_privacy(db, user_id, patch)
    return {
        "share_itinerary": bool(setting.share_itinerary),
        "share_summary": bool(setting.share_summary),
    }


def elder_overview(
    db: Session, family_user_id: uuid.UUID, elder_id: uuid.UUID
) -> dict:
    """家属查看老人概况：未绑定 403；未授权项不下发。"""
    if not rds.is_family_bound(db, elder_id, family_user_id):
        raise AppError("FAMILY_NOT_BOUND", "还没有绑定这位家人", 403)
    elder = rds.get_user_by_id(db, elder_id)
    if elder is None:
        raise AppError("ELDER_NOT_FOUND", "没找到这个账号", 404)
    setting = rds.get_or_create_privacy(db, elder_id)
    summaries: List[str] = []
    if setting.share_summary:
        summaries = [
            row.summary for row in rds.get_summaries(db, elder_id, 5)
        ]
    return {
        "elder_id": str(elder.user_id),
        "elder_username": elder.username,
        "protected": not (setting.share_summary or setting.share_itinerary),
        "share_itinerary": bool(setting.share_itinerary),
        "share_summary": bool(setting.share_summary),
        "summaries": summaries,
    }