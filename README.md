# Alma（拾忆·守常）— 老年人 AI 陪伴系统

「知叙（Zhixu）」AI 陪伴系统，含 **FastAPI 后端** 与 **Android 原生 APP（Kotlin + XML）**。
提供陪伴对话、记忆拾忆（摘要/画像）、守常关怀、生活助手（天气/时间）与适老化交互。

> 需求 / 设计 / 任务文档见 `.codeartsdoer/specs/alma_companion/`（spec.md / design.md / tasks.md）。
> 开发全景留痕见 `process.md`。

## 目录结构

```
backend/    FastAPI 后端（routes→services→models/schemas 严格分层）
  app/core/       config / security / logging / exceptions / metrics
  app/routes/     仅参数校验与转发
  app/services/   业务逻辑与 RDS/Redis/CodeArts/MCP 唯一出口
  app/models/     SQLAlchemy 5 张表
  app/schemas/    Pydantic 契约
  app/mcp_servers/ weather / time（stdio + JSON-RPC）
  tests/          pytest 集成测试
android/    Android 原生工程（Kotlin + XML，MVVM）
```

## 后端运行

环境：Python 3.11+。

```bash
cd backend
pip install -r requirements.txt
cp .env.example .env        # [DEV] 填入真实 RDS / Redis / CodeArts / 天气 / JWT / 字段加密密钥
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

- 启动时自动幂等建表（5 张表）并创建演示账号 `demo / demo1234`（生产请修改 `.env` 中 `DEMO_PASSWORD` 或关闭）。
- 接口文档：`http://<host>:8000/docs`；健康检查 `/health`；指标 `/metrics`。
- 9 个业务接口统一前缀 `/api/v1`：`auth/login`、`chat/message`、`memory/profile`(GET/PUT)、`memory/summaries`、`life/weather`、`life/time`、`shouchang/notifications`(GET + ack)。
- 数据依赖华为云 RDS(PostgreSQL) 与 Redis；CodeArts 编排地址与天气 Key 均经环境变量注入，未配置时对话/关怀自动走温和兜底话术。

### 测试

```bash
cd backend
python -m pytest tests/ -q      # 12 项集成测试（SQLite 内存库）
```

## MCP 工具

`app/mcp_servers/` 下 `weather_server.py` / `time_server.py` 以 stdio + 逐行 JSON-RPC 提供 `tools/list` 与 `tools/call`；
已在 `.codeartsdoer/mcp/mcp_settings.json` 注册为 `alma-weather` / `alma-time`。天气需 `WEATHER_API_KEY`（OpenWeatherMap）。

## Android 打包（CodeArts Build → APK）

环境要求：**JDK 17**；**Android SDK Platform 34 + Build-Tools 34**；`ANDROID_HOME` 或 `android/local.properties` 指向 SDK。

```bash
# 首次若缺少 gradle-wrapper.jar（二进制未入库），先生成 wrapper（二选一）：
#   方式A（本地已装 gradle）：cd android && gradle wrapper --gradle-version 8.2
#   方式B：用 Android Studio 打开 android/ 目录，自动生成 wrapper
cd android
./gradlew assembleDebug
```

产物路径：`android/app/build/outputs/apk/debug/app-debug.apk`。

- 客户端访问后端地址在 `com.alma.data.remote.ApiClient.baseUrl`（默认 `http://10.0.2.2:8000/`，模拟器指向宿主机；真机改为后端可访问地址）。
- 适老化：正文 ≥ 24sp、高对比度配色、触控热区 ≥ 48dp、首页一键语音入口、两级内导航、TTS 播报 + 语音识别。

## 安全与合规（P0）

- 配置与密钥全部经 `pydantic-settings` / 环境变量读取，代码零硬编码；`.env` 已在 `.gitignore` 忽略。
- 口令 bcrypt 哈希、JWT 鉴权；真实姓名/手机号对称加密；日志脱敏（手机号/口令/令牌）。
- SQL 全部经 SQLAlchemy 参数绑定；`routes/` 不写 SQL/Redis/模型调用；编排外置 CodeArts，本地唯一模型出口为 `services/codearts_client.py`。