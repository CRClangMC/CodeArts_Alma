"""FastAPI 应用入口：路由聚合、CORS、统一异常处理、监控中间件与守常调度。

分层边界：本文件仅做装配，不承载业务逻辑（P0 规则 7）。
"""

import logging

from apscheduler.schedulers.background import BackgroundScheduler
from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from app.core.config import get_settings
from app.core.exceptions import AppError
from app.core.logging import configure_logging
from app.core.metrics import MetricsMiddleware, snapshot
from app.routes import auth, chat, events, family, life, memory, shouchang, ws

configure_logging()
logger = logging.getLogger(__name__)
settings = get_settings()

app = FastAPI(title="Alma · 拾忆·守常 API", version="1.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)
app.add_middleware(MetricsMiddleware)


@app.exception_handler(AppError)
async def handle_app_error(request: Request, exc: AppError) -> JSONResponse:
    """业务异常统一转换为 {code, message, trace_id}。"""
    return JSONResponse(
        status_code=exc.status_code,
        content={"code": exc.code, "message": exc.message, "trace_id": exc.trace_id},
    )


@app.exception_handler(Exception)
async def handle_unexpected_error(request: Request, exc: Exception) -> JSONResponse:
    """未预期异常兜底，不向客户端暴露技术细节。"""
    logger.exception("未预期异常")
    return JSONResponse(
        status_code=500,
        content={
            "code": "INTERNAL_ERROR",
            "message": "系统开了个小差，请稍后再试",
            "trace_id": None,
        },
    )


_prefix = settings.API_V1_PREFIX
app.include_router(auth.router, prefix=_prefix)
app.include_router(chat.router, prefix=_prefix)
app.include_router(memory.router, prefix=_prefix)
app.include_router(life.router, prefix=_prefix)
app.include_router(shouchang.router, prefix=_prefix)
app.include_router(events.router, prefix=_prefix)
app.include_router(family.router, prefix=_prefix)
app.include_router(ws.router, prefix=_prefix)

_scheduler: BackgroundScheduler | None = None


@app.get("/health")
def health() -> dict:
    """健康检查。"""
    return {"status": "ok", "app": settings.APP_NAME}


@app.get("/metrics")
def metrics() -> dict:
    """监控指标快照。"""
    return snapshot()


def _seed_demo_user() -> None:
    """首次启动若演示账号不存在则创建（供联调登录）。生产请修改 DEMO_PASSWORD 或关闭。"""
    from app.core.security import hash_password
    from app.services import rds

    session = rds.get_session_factory()()
    try:
        if rds.get_user_by_username(session, settings.DEMO_USERNAME) is None:
            rds.create_user(
                session,
                settings.DEMO_USERNAME,
                hash_password(settings.DEMO_PASSWORD),
            )
            logger.info("已创建演示账号：%s", settings.DEMO_USERNAME)
    except (OSError, RuntimeError) as exc:
        logger.warning("演示账号初始化跳过：%s", type(exc).__name__)
    finally:
        session.close()


def _scheduled_shouchang() -> None:
    """守常定时任务：按信号源生成主动关怀（无信号源安全返回）。"""
    from app.services import rds
    from app.services.shouchang_service import generate_due_notifications

    session = rds.get_session_factory()()
    try:
        generate_due_notifications(session)
    except (OSError, RuntimeError) as exc:
        logger.warning("守常调度执行异常：%s", type(exc).__name__)
    finally:
        session.close()


@app.on_event("startup")
def _on_startup() -> None:
    """启动时幂等建表并拉起守常调度器；建表失败不阻断启动。"""
    global _scheduler
    try:
        from app.models.init_db import init_models
        from app.services import rds

        init_models(rds.get_engine())
        _seed_demo_user()
    except (OSError, RuntimeError, ImportError) as exc:
        logger.warning("启动建表跳过：%s", type(exc).__name__)
    _scheduler = BackgroundScheduler()
    _scheduler.add_job(_scheduled_shouchang, "interval", minutes=30, id="shouchang")
    _scheduler.start()
    logger.info("守常调度器已启动")


@app.on_event("shutdown")
def _on_shutdown() -> None:
    """关闭调度器。"""
    if _scheduler is not None:
        _scheduler.shutdown(wait=False)