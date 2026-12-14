# Alma（拾忆·守常）— 老年人 AI 陪伴系统

「知叙（Zhixu）」AI 陪伴系统，含 **FastAPI 后端** 与 **Android 原生 APP（Kotlin + XML）**。
提供陪伴对话、记忆拾忆（摘要 / 画像）、守常关怀、生活助手（天气 / 时间）、家属协同与适老化交互。

> 交付包（推送到 GitHub 仓库根，本地工作区对应 `runtime/`）：`backend/`、`android/`、`docs/`、`process.md`、`完整部署流程.md`；APK 构建产物通过 GitHub Releases 发布，不随仓库提交。
> 开发全景留痕见 `process.md`；生产部署与回滚流程见 `完整部署流程.md`。

## 功能概览

- **陪伴对话**：`POST /api/v1/chat/stream`（SSE 流式）与 `POST /api/v1/chat/message`（非流式），DeepSeek 推理，客户端可透传工具声明。
- **记忆拾忆**：对话完成后后台提炼摘要与画像（优先 CodeArts 编排，未配置或返回空时回落 DeepSeek JSON 模式）；摘要写入 `conversation_summaries`，画像合并 `user_profiles`。
- **对话摘要同步（家长端）**：老人开启「对话摘要同步」（`privacy_settings.share_summary=true`）后，家长可通过 `GET /api/v1/family/elders/{elder_id}/overview` 查看最近 5 条摘要；未授权时返回 `protected=true` 且不返回摘要。
- **守常关怀**：`/api/v1/shouchang/notifications` 查询与确认关怀提醒。
- **生活助手**：`/api/v1/life/weather`、`/api/v1/life/time`。
- **家属协同**：绑定/解绑、隐私开关、家人可读概况（脱敏、按授权裁剪），支持 `FAMILY_STRICT_ROLE` 严格角色校验（默认关闭）。
- **适老化**：正文 ≥ 24sp、高对比度配色、触控热区 ≥ 48dp、首页一键语音入口、两级内导航、TTS 播报 + 语音识别。

## 界面截图

> 截图来自演示账号（`demo` / `family_demo`）的实机界面，实际界面以当前构建版本为准。

### 老人端 · 陪伴对话（知叙）

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-home.jpg" width="220" alt="老人端聊天首页" /><br /><sub>「和知叙聊天」首页：知叙主动问候，按住说话或打字</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-fall-report.jpg" width="220" alt="摔倒求助对话" /><br /><sub>摔倒求助：老人说「我摔倒了」，知叙安抚并询问是否帮您拨打 120</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-fall-confirm.jpg" width="220" alt="拨打 120 二次确认" /><br /><sub>紧急呼叫二次确认：10 秒倒计时，按「取消」则不拨打</sub></td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-dial-confirm.jpg" width="220" alt="拨打电话二次确认" /><br /><sub>拨打电话前同样先确认：倒计时结束自动拨打，可随时取消</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-shopping-list.jpg" width="220" alt="买菜清单" /><br /><sub>买菜清单：说「明天买菜买萝卜芹菜西瓜」即逐项加入清单</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/elder-chat-medicine-reminder.jpg" width="220" alt="吃药提醒" /><br /><sub>吃药提醒：说「每天 18:50 提醒我吃药」即设置闹钟</sub></td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/elder-reminder-list.jpg" width="220" alt="我的备忘清单" /><br /><sub>「我的备忘清单」：闹钟和提醒、日程、买菜清单集中查看</sub></td>
    <td></td>
    <td></td>
  </tr>
</table>

### 老人端 · 守常守护与设置

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/screenshots/elder-shouchang-silent.jpg" width="220" alt="守常静默守护提示" /><br /><sub>「守常 · 静默守护」：长时间未操作或遇到危险时自动通知家人，不打扰只守护</sub></td>
    <td align="center" width="50%"><img src="docs/screenshots/elder-settings-shouchang-sync.jpg" width="220" alt="守常守护与给家人的同步" /><br /><sub>设置：守常守护（后台）开关与「给家人的同步」（行程同步 / 对话摘要同步）</sub></td>
  </tr>
  <tr>
    <td align="center" width="50%"><img src="docs/screenshots/elder-settings-permissions.jpg" width="220" alt="权限说明" /><br /><sub>权限说明：通知提醒、拨打电话 / 联系人、麦克风、屏幕截图逐项说明用途</sub></td>
    <td align="center" width="50%"><img src="docs/screenshots/elder-settings-floating-reminder.jpg" width="220" alt="桌面大字提醒" /><br /><sub>桌面大字提醒（悬浮）：App 在后台也能弹出吃药、摔倒、日程大字提醒</sub></td>
  </tr>
</table>

### 家长端 · 家人关怀

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/screenshots/family-bind-elder.jpg" width="220" alt="家长端绑定家人" /><br /><sub>「家人关怀」：输入家人账号并绑定，即可查看近况与紧急提醒</sub></td>
    <td align="center" width="50%"><img src="docs/screenshots/family-elder-overview.jpg" width="220" alt="家长端近况与对话摘要" /><br /><sub>「demo 的近况」：行程同步、对话摘要同步显示已开启，并展示最近对话摘要</sub></td>
  </tr>
</table>

## 目录结构（交付包）

```
backend/    FastAPI 后端（routes→services→models/schemas 严格分层）
  app/core/       config / security / logging / exceptions / metrics
  app/routes/     仅参数校验与转发
  app/services/   业务逻辑与 RDS / Redis / CodeArts / DeepSeek / MCP 出口
  app/models/     SQLAlchemy 数据表
  app/schemas/    Pydantic 契约
  app/mcp_servers/ weather / time（stdio + JSON-RPC）
  tests/          pytest 测试（SQLite 内存库）
android/    Android 原生工程（Kotlin + XML，MVVM，elder / family 两个 flavor）

docs/screenshots/    界面截图（README 配图）
process.md          开发全景留痕（每轮变更、验证与遗留项）
完整部署流程.md       生产部署、冒烟与回滚流程
```

## 后端运行

环境：Python 3.11+。

```bash
cd backend
pip install -r requirements.txt
cp .env.example .env        # [DEV] 按 .env.example 填写真实配置
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

关键环境变量（均在 `.env` 中配置，仓库不提交真实值）：

- `RDS_HOST` / `RDS_PORT` / `RDS_USER` / `RDS_PASSWORD` / `RDS_DBNAME`：PostgreSQL
- `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD`：会话上下文缓存
- `JWT_SECRET` / `FIELD_ENC_KEY`：鉴权与字段加密密钥
- `DEEPSEEK_API_KEY` / `DEEPSEEK_BASE_URL` / `DEEPSEEK_MODEL` / `DEEPSEEK_TIMEOUT_SECONDS`：对话与摘要提炼
- `CODEARTS_AGENT_ENDPOINT` / `CODEARTS_AGENT_TOKEN`（可选）：CodeArts 编排；未配置时摘要回落 DeepSeek，对话走 DeepSeek
- `WEATHER_API_KEY`：天气（OpenWeatherMap）
- `DEMO_USERNAME` / `DEMO_PASSWORD`：启动时创建的演示账号（默认 `demo`，生产请务必修改）
- `FAMILY_STRICT_ROLE`：家长端严格角色校验开关（默认 `false`）

启动时自动幂等建表并补齐迁移（含 `users.role`）。接口文档：`http://<host>:8000/docs`；健康检查 `/health`；指标 `/metrics`。

### 主要接口（统一前缀 `/api/v1`）

- 认证：`POST auth/login`、`GET auth/me`
- 对话：`POST chat/message`、`POST chat/stream`
- 记忆：`GET/PUT memory/profile`、`GET memory/summaries`、`POST memory/archive`
- 家属：`POST family/bind`、`GET family/elders`、`DELETE family/elders/{elder_id}`、`GET/PUT family/privacy`、`GET family/elders/{elder_id}/overview`
- 事件：`POST events/tool-call`、`POST events/fall`、`POST events/shouchang-trigger`、`POST events/heartbeat`、`GET events/heartbeat/status`、`POST events/vision-tap`
- 生活：`POST life/weather`、`POST life/time`
- 守常：`GET shouchang/notifications`、`POST shouchang/notifications/{id}/ack`

### 对话摘要同步链路

1. 老人端发送对话（`/chat/stream` 或 `/chat/message`）并收到回复后，后端通过 `BackgroundTasks` 调度 `memory_service.summarize_in_background`（独立数据库会话，失败仅记日志，不影响主链路）。
2. `memory_service.summarize_and_update` 调用 `deepseek_client.extract_memory`（未配置 CodeArts 或返回空时）提炼 JSON 摘要与画像线索；空摘要跳过写入。
3. 摘要写入 `conversation_summaries`，画像合并写入 `user_profiles`。
4. 家长端 `overview` 仅在老人 `share_summary=true` 时返回最近 5 条摘要，否则 `protected=true` 且不返回摘要。

### 测试

```bash
cd backend
python -m pytest tests/ -q      # 75 项测试（SQLite 内存库；测试环境禁止真实外呼）
```

## MCP 工具

`backend/app/mcp_servers/` 下 `weather_server.py` / `time_server.py` 以 stdio + 逐行 JSON-RPC 提供 `tools/list` 与 `tools/call`。
天气需 `WEATHER_API_KEY`（OpenWeatherMap）。

## Android 打包

环境要求：**JDK 17**；**Android SDK Platform 34 + Build-Tools 34**；`ANDROID_HOME` 或 `android/local.properties` 指向 SDK。

```bash
cd android
./gradlew assembleDebug
```

- 两个 flavor：`elder`（包名 `com.alma`，含离线语音模型）与 `family`（包名 `com.alma.family`）。
- 后端地址可通过 Gradle 属性注入（`-Palma.baseUrl=http://<host>:8000/`），默认 `http://10.0.2.2:8000/`（模拟器指向宿主机）。

### 已构建 APK（GitHub Releases）

APK 二进制不随仓库提交（`.gitignore` 已忽略 `*.apk`），构建产物发布在 **GitHub Releases**：

https://github.com/CRClangMC/CodeArts_Alma/releases

可在对应的 Release 资源中下载老人端与家长端 APK。本地 `release/` 目录保留待上传的构建产物：

| 文件 | 端 | 大小（字节） | MD5 |
| --- | --- | --- | --- |
| `release/app-debug.apk` | 老人端（含离线语音模型） | 420,518,751 | `710e05673fb697ffacc1ac6c7d443f24` |
| `release/app-family-debug.apk` | 家长端 | 20,730,257 | `f7319ead8bead350583787770fd0aa7d` |

## 安全与合规（P0）

- 配置与密钥全部经 `pydantic-settings` / 环境变量读取，代码零硬编码；`.env` 已在 `.gitignore` 忽略。
- 口令 bcrypt 哈希、JWT 鉴权；真实姓名 / 手机号对称加密；日志脱敏（不打印姓名、手机号、口令、令牌、摘要原文或密钥）。
- SQL 全部经 SQLAlchemy 参数绑定；`routes/` 不写 SQL / Redis / 模型调用；业务逻辑在 `services/`。
- 对话摘要同步严格受 `share_summary` 授权控制，未绑定家长访问概况返回 403 `FAMILY_NOT_BOUND`。