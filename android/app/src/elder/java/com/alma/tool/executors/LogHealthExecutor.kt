package com.alma.tool.executors

import android.content.Context
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.alma.tool.local.HealthLogStore
import com.google.gson.JsonObject

/** 健康记录：指标/数值/时间，落本地库并回读（本地 SQLite）。 */
class LogHealthExecutor(context: Context) : ToolExecutor {

    private val store = HealthLogStore(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val metric = args.get("metric")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (metric.isEmpty()) return fail("您要记什么指标呀？比如血压。")
        val value = args.get("value")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (value.isEmpty()) return fail("您记的数值是多少呀？")
        val measuredAt = args.get("measured_at")?.takeIf { it.isJsonPrimitive }?.asString
        store.add(metric, value, measuredAt)
        val today = store.listToday()
        val tail = if (today.isNotEmpty()) "今天记了：${today.joinToString("、")}" else ""
        return ok("记下了，$metric $value。$tail".trim())
    }
}