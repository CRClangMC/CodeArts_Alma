# Alma（拾忆·守常）— 老年人 AI 陪伴系统

Alma（拾忆·守常）是一个面向居家养老场景的开源项目：由 **Android 原生客户端**（老人端 + 家长端）与 **FastAPI 后端服务** 组成，围绕「**陪伴、记忆、守护、协同**」四个关键词，让老人有人聊、有人记、有人守，也让在外的家人随时放心。

项目内置 AI 陪伴角色「**知叙（Zhixu）**」，可以陪老人聊天、记住生活琐事、协助设置提醒；在老人授权的前提下，把行程与对话摘要同步给家人；当检测到摔倒、长时间无操作或紧急求助时，及时提醒家人。界面遵循适老化设计，按钮大、字大、对比度高，支持语音说话与播报。

## 项目简介

### 为什么做这个项目

许多独居或子女不在身边的老人，日常缺少陪伴与照应：想记的事容易忘，遇到摔倒、急事时难以第一时间联系家人，而子女也希望了解父母近况，又不想过度打扰他们的生活。

Alma 尝试用 AI 与轻量的家属协同解决这些问题：

- **老人端**：通过语音或文字与「知叙」自然交流，聊天中获得陪伴，也能顺口设置吃药提醒、买菜清单、日程闹钟。
- **记忆拾忆**：对话结束后，后台自动提炼对话摘要与老人画像，沉淀长期记忆，让陪伴更连贯。
- **守常守护**：在后台持续关注安全状态，摔倒、长时间静默、危急求助时及时通知家人；紧急拨号前一定先确认，绝不擅自拨打。
- **家长端**：绑定老人账号后查看脱敏后的近况、行程与对话摘要，是否同步由老人通过隐私开关决定。

### 适合谁

- **老年用户**：希望有人陪伴聊天、帮忙记事、遇到情况能及时通知家人。
- **老人家属**：希望远程了解父母近况、接收紧急提醒。
- **开发者与开源社区**：希望基于 FastAPI + Android 构建适老化 AI 应用或二次开发。

### 系统组成

| 组成部分 | 说明 |
| --- | --- |
| 老人端 APP | 包名 `com.alma`，Kotlin + XML 原生开发，含离线语音模型、知叙聊天、备忘清单、守常守护与适老化交互 |
| 家长端 APP | 包名 `com.alma.family`，绑定家人账号，查看近况、行程同步、对话摘要同步与紧急提醒 |
| 后端服务 | Python FastAPI，负责认证鉴权、对话编排出口、记忆摘要、家属绑定与隐私授权、事件与生活助手接口 |
| 数据与 AI 依赖 | PostgreSQL（业务数据）+ Redis（会话上下文）+ DeepSeek（对话与摘要提炼）+ CodeArts 编排（可选）+ MCP 工具 |

### 核心功能

**老人端**

- **陪伴对话**：与知叙语音或文字聊天，支持流式回复与语音播报。
- **生活助手**：查天气、查时间，语音记账式加入买菜清单，设置吃药提醒与日程闹钟。
- **紧急求助**：说「我摔倒了」等求助即可触发紧急呼叫流程，拨打 120 或电话前有 10 秒倒计时二次确认，可随时取消。
- **守常守护**：后台静默守护，摔倒、长时间未操作、危急求助及时提醒家人；支持桌面大字悬浮提醒。
- **备忘清单**：闹钟和提醒、日程、买菜清单一处集中查看与删除。
- **隐私控制**：行程同步、对话摘要同步开关均由老人自主决定。
- **适老化设计**：正文 ≥ 24sp、高对比度配色、触控热区 ≥ 48dp、首页一键语音入口、两级内导航、TTS 播报 + 语音识别。

**家长端**

- **绑定家人**：输入家人账号即可绑定。
- **近况查看**：查看老人脱敏后的近况、行程与最近对话摘要。
- **无授权不展示**：老人关闭同步后，仅显示「对方已保护隐私」，不泄露摘要内容。
- **紧急提醒**：接收家人的紧急事件提醒并查看处理情况。

**后端与 AI 能力**

- **记忆拾忆**：对话完成后后台提炼摘要与画像（优先 CodeArts 编排，未配置或返回空时回落 DeepSeek JSON 模式）；摘要写入 `conversation_summaries`，画像合并 `user_profiles`。
- **对话摘要同步**：老人开启「对话摘要同步」（`privacy_settings.share_summary=true`）后，家长可通过 `GET /api/v1/family/elders/{elder_id}/overview` 查看最近 5 条摘要；未授权时返回 `protected=true` 且不返回摘要。
- **守常关怀**：`/api/v1/shouchang/notifications` 查询与确认关怀提醒。
- **家属协同**：绑定/解绑、隐私开关、家人可读概况（脱敏、按授权裁剪），支持 `FAMILY_STRICT_ROLE` 严格角色校验（默认关闭）。
- **生活助手**：`/api/v1/life/weather`、`/api/v1/life/time`。
- **开放接口与 MCP**：统一 `/api/v1` REST 接口与 `docs` 在线文档；内置天气 / 时间 MCP 工具服务。

### 技术栈

| 层级 | 技术 |
| --- | --- |
| Android 客户端 | Kotlin、XML、MVVM、Gradle（`elder` / `family` 两个 flavor） |
| 后端框架 | Python 3.11+、FastAPI、Pydantic、SQLAlchemy、pytest |
| 存储与缓存 | PostgreSQL、Redis |
| AI 与编排 | DeepSeek API（对话 + 摘要 JSON 提炼）、CodeArts Agent（可选编排入口） |
| 工具协议 | MCP（stdio + 逐行 JSON-RPC，内置天气、时间服务） |

### 系统架构

```
┌─────────────────┐          ┌─────────────────┐
│   老人端 APP     │          │   家长端 APP     │
│  com.alma       │          │ com.alma.family │
└────────┬────────┘          └────────┬────────┘
         │ HTTPS / SSE                │ HTTPS
         └──────────────┬─────────────┘
                        ▼
             ┌─────────────────────┐
             │   FastAPI Backend   │
             │  routes → services  │
             │  models / schemas   │
             └──┬───────┬───────┬──┘
                │       │       │
          PostgreSQL  Redis  DeepSeek / CodeArts / MCP
```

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

## 目录结构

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
process.md          开发过程与变更记录
完整部署流程.md       生产部署、冒烟与回滚流程
```

## 快速开始

### 环境要求

- 后端：Python 3.11+
- 数据依赖：PostgreSQL、Redis
- Android 构建：JDK 17、Android SDK Platform 34 + Build-Tools 34（`ANDROID_HOME` 或 `android/local.properties` 指向 SDK）
- 第三方密钥：DeepSeek API Key（对话与摘要提炼）；天气、CodeArts 编排为可选配置

### 后端运行

```bash
cd backend
pip install -r requirements.txt
cp .env.example .env        # 按 .env.example 填写真实配置
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

启动时自动幂等建表并补齐迁移（含 `users.role`）。接口文档：`http://<host>:8000/docs`；健康检查 `/health`；指标 `/metrics`。

### Android 构建

```bash
cd android
./gradlew assembleDebug
```

- 两个 flavor：`elder`（包名 `com.alma`，含离线语音模型）与 `family`（包名 `com.alma.family`）。
- 后端地址可通过 Gradle 属性注入（`-Palma.baseUrl=http://<host>:8000/`），默认 `http://10.0.2.2:8000/`（模拟器指向宿主机）。

## 配置说明

关键环境变量（均在 `.env` 中配置，仓库不提交真实值）：

- `RDS_HOST` / `RDS_PORT` / `RDS_USER` / `RDS_PASSWORD` / `RDS_DBNAME`：PostgreSQL
- `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD`：会话上下文缓存
- `JWT_SECRET` / `FIELD_ENC_KEY`：鉴权与字段加密密钥
- `DEEPSEEK_API_KEY` / `DEEPSEEK_BASE_URL` / `DEEPSEEK_MODEL` / `DEEPSEEK_TIMEOUT_SECONDS`：对话与摘要提炼
- `CODEARTS_AGENT_ENDPOINT` / `CODEARTS_AGENT_TOKEN`（可选）：CodeArts 编排；未配置时摘要回落 DeepSeek，对话走 DeepSeek
- `WEATHER_API_KEY`：天气（OpenWeatherMap）
- `DEMO_USERNAME` / `DEMO_PASSWORD`：启动时创建的演示账号（默认 `demo`，生产请务必修改）
- `FAMILY_STRICT_ROLE`：家长端严格角色校验开关（默认 `false`）

## API 接口

统一前缀 `/api/v1`：

- 认证：`POST auth/login`、`GET auth/me`
- 对话：`POST chat/message`、`POST chat/stream`（SSE 流式）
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

## 测试

```bash
cd backend
python -m pytest tests/ -q      # 75 项测试（SQLite 内存库；测试环境禁止真实外呼）
```

## MCP 工具

`backend/app/mcp_servers/` 下 `weather_server.py` / `time_server.py` 以 stdio + 逐行 JSON-RPC 提供 `tools/list` 与 `tools/call`。
天气需 `WEATHER_API_KEY`（OpenWeatherMap）。

## APK 发布

APK 二进制不随仓库提交（`.gitignore` 已忽略 `*.apk`），构建产物发布在 **GitHub Releases**：

https://github.com/CRClangMC/CodeArts_Alma/releases

可在对应的 Release 资源中下载老人端与家长端 APK。本地 `release/` 目录保留待上传的构建产物：

| 文件 | 端 | 大小（字节） | MD5 |
| --- | --- | --- | --- |
| `release/app-debug.apk` | 老人端（含离线语音模型） | 420,518,751 | `710e05673fb697ffacc1ac6c7d443f24` |
| `release/app-family-debug.apk` | 家长端 | 20,730,257 | `f7319ead8bead350583787770fd0aa7d` |

## 文档

- [process.md](process.md)：开发过程、每轮变更、验证与遗留项
- [完整部署流程.md](完整部署流程.md)：生产部署、冒烟验证与回滚流程