package com.alma.tool

import com.google.gson.Gson

/**
 * 本地 Function Calling 模块声明（design §2.2.3 的 15 个 + 第九轮缺陷修复新增 `get_current_time`）。
 * 数据驱动：增删工具只改此处声明与 [com.alma.tool.ToolDispatcher] 的执行器映射。
 */
object ToolRegistry {

    private val gson = Gson()

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "set_alarm",
            description = "设置闹钟",
            params = listOf(
                ToolParam("time", "string", required = true, description = "24 小时制 HH:mm"),
                ToolParam("label", "string", description = "闹钟名称")
            ),
            askHint = "几点叫您"
        ),
        ToolSpec(
            name = "manage_shopping_list",
            description = "管理买菜清单",
            params = listOf(
                ToolParam("action", "string", required = true, enumValues = listOf("add", "remove", "list")),
                ToolParam("item", "string", description = "物品名称")
            ),
            askHint = "买什么"
        ),
        ToolSpec(
            name = "manage_reminder",
            description = "查看或删除闹钟、吃药提醒、日程提醒",
            params = listOf(
                ToolParam("action", "string", required = true, enumValues = listOf("list", "remove")),
                ToolParam(
                    "type",
                    "string",
                    enumValues = listOf("alarm", "medication", "schedule"),
                    description = "提醒类型；删除时必填"
                ),
                ToolParam(
                    "title",
                    "string",
                    description = "提醒名称；删除时必填，首尾空白会被忽略"
                )
            ),
            askHint = "查什么提醒、删哪个提醒"
        ),
        ToolSpec(
            name = "set_medication_reminder",
            description = "设置吃药提醒",
            params = listOf(
                ToolParam("medicine", "string", required = true, description = "药名"),
                ToolParam("time", "string", required = true, description = "HH:mm"),
                ToolParam("frequency", "string", description = "频率，如每天")
            ),
            askHint = "吃什么药、几点吃"
        ),
        ToolSpec(
            name = "emergency_call",
            description = "紧急呼叫（拨打 120 等）",
            params = listOf(
                ToolParam("contact", "string", description = "联系人"),
                ToolParam("number", "string", description = "号码")
            ),
            askHint = "打给谁",
            sensitive = true,
            countdownSeconds = 10
        ),
        ToolSpec(
            name = "get_weather",
            description = "查询天气",
            params = listOf(ToolParam("location", "string", description = "城市")),
            askHint = "查哪个城市"
        ),
        ToolSpec(
            name = "get_current_time",
            description = "查询当前日期和时间（现在几点、今天几号、星期几）",
            params = emptyList(),
            askHint = "查时间"
        ),
        ToolSpec(
            name = "get_news",
            description = "讲一段简短新闻",
            params = listOf(
                ToolParam("topic", "string", description = "主题"),
                ToolParam("count", "integer", description = "条数")
            ),
            askHint = "想听哪方面"
        ),
        ToolSpec(
            name = "log_health",
            description = "记录健康数据",
            params = listOf(
                ToolParam("metric", "string", required = true, description = "指标，如血压"),
                ToolParam("value", "string", required = true, description = "数值"),
                ToolParam("measured_at", "string", description = "测量时间")
            ),
            askHint = "记录什么指标、多少"
        ),
        ToolSpec(
            name = "play_music",
            description = "播放音乐",
            params = listOf(
                ToolParam("query", "string", description = "曲目或类型"),
                ToolParam("action", "string", enumValues = listOf("play", "pause", "next"))
            ),
            askHint = "想听什么"
        ),
        ToolSpec(
            name = "set_schedule",
            description = "设置日程提醒",
            params = listOf(
                ToolParam("title", "string", required = true, description = "日程内容"),
                ToolParam("time", "string", required = true, description = "HH:mm")
            ),
            askHint = "提醒什么事、几点"
        ),
        ToolSpec(
            name = "call_family",
            description = "给家人打电话",
            params = listOf(ToolParam("member", "string", required = true, description = "家人称呼")),
            askHint = "给哪位家人打",
            sensitive = true,
            countdownSeconds = 0
        ),
        ToolSpec(
            name = "toggle_flashlight",
            description = "开关手电筒",
            params = listOf(ToolParam("on", "boolean", required = true, description = "开或关")),
            askHint = "开还是关"
        ),
        ToolSpec(
            name = "add_voice_memo",
            description = "记一条备忘",
            params = listOf(ToolParam("content", "string", required = true, description = "备忘内容")),
            askHint = "记什么"
        ),
        ToolSpec(
            name = "tap_by_text",
            description = "帮用户在屏幕上点击指定文字或按钮（需无障碍已开启）",
            params = listOf(
                ToolParam("text", "string", required = true, description = "要点击的文字")
            ),
            askHint = "点哪里",
            sensitive = true,
            countdownSeconds = 0
        ),
        ToolSpec(
            name = "launch_app",
            description = "打开手机上的应用，如微信、支付宝、设置",
            params = listOf(
                ToolParam("app", "string", required = true, description = "应用名称，如 微信")
            ),
            askHint = "打开哪个应用",
            sensitive = true,
            countdownSeconds = 0
        )
    )

    fun spec(name: String): ToolSpec? = specs.firstOrNull { it.name == name }

    /** 上送后端的 tools 声明 JSON 数组。 */
    fun toolsJson(): String = gson.toJson(specs.map { it.toOpenAiTool() })
}