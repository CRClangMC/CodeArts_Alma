"""建表入口：基于 ORM 元数据创建全部表（幂等），统一由 SQLAlchemy 生成 DDL。"""

import logging

from sqlalchemy import Engine

from app.models import Base

logger = logging.getLogger(__name__)


def init_models(engine: Engine) -> None:
    """创建所有已注册模型对应的数据库表（已存在则跳过）。"""
    Base.metadata.create_all(bind=engine)
    logger.info("数据库表结构已就绪（5 张表）")