"""建表入口：基于 ORM 元数据创建全部表（幂等），统一由 SQLAlchemy 生成 DDL。"""

import logging

from sqlalchemy import Engine, inspect, text
from sqlalchemy.exc import SQLAlchemyError

from app.models import Base

logger = logging.getLogger(__name__)

_USERS_ROLE_DDL = (
    "ALTER TABLE users ADD COLUMN role VARCHAR(16) NOT NULL DEFAULT 'elder'"
)


def _ensure_users_role_column(engine: Engine) -> None:
    """为旧库幂等补齐 users.role 列（固定 DDL，不拼接任何用户输入）。"""
    try:
        columns = {col["name"] for col in inspect(engine).get_columns("users")}
        if "role" in columns:
            return
        with engine.begin() as conn:
            conn.execute(text(_USERS_ROLE_DDL))
        logger.info("数据库迁移完成：users.role 已补齐")
    except SQLAlchemyError as exc:
        logger.warning("数据库迁移失败（users.role）：%s", type(exc).__name__)


def init_models(engine: Engine) -> None:
    """创建所有已注册模型对应的数据库表（已存在则跳过），并补齐增量列。"""
    Base.metadata.create_all(bind=engine)
    _ensure_users_role_column(engine)
    logger.info("数据库表结构已就绪（5 张表）")