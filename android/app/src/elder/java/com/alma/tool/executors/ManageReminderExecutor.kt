package com.alma.tool.executors

import android.content.Context
import com.alma.tool.ObjectType
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.local.LocalAlarmScheduler
import com.alma.tool.local.ReminderStore
import com.google.gson.JsonObject

/**
 * 提醒查询与删除（R9-T2）：补齐「只增不删」的能力缺口。
 *
 * - `list`：按类型列出闹钟 / 吃药 / 日程并口语回读（不改变状态，`objectType` 记 `OTHER`）；
 * - `remove`：精确优先→包含匹配定位（纯函数 `filterReminders`），命中后**先删库再撤销系统闹钟**；
 *   不做二次确认——「说了就删」是老人明确要求（`spec.md` 7.4.5-3）。
 */
class ManageReminderExecutor(context: Context) : ToolExecutor {

    private val reminders = ReminderStore(context)
    private val scheduler = LocalAlarmScheduler(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val action = args.get("action")?.takeIf { it.isJsonPrimitive }?.asString ?: "list"
        val type = textArg(args, "type")
        val title = textArg(args, "title")
        return when (action) {
            "remove" -> remove(type, title)
            else -> list(type)
        }
    }

    private fun list(type: String?): ToolExecutionResult {
        val items = reminders.list(type)
        if (items.isEmpty()) {
            return ToolExecutionResult(
                success = true,
                speech = "您还没有${rangeLabel(type)}，想让我记什么就说一声",
                objectType = ObjectType.OTHER
            )
        }
        val spoken = items.take(5).joinToString("；") {
            "${typeLabel(it.type)}${it.title}，${it.timeText}"
        }
        val suffix = if (items.size > 5) "，还有${items.size - 5}条" else ""
        return ToolExecutionResult(
            success = true,
            speech = "您有这些提醒：$spoken$suffix",
            objectType = ObjectType.OTHER
        )
    }

    private fun remove(type: String?, title: String?): ToolExecutionResult {
        if (title.isNullOrBlank()) {
            return failReminder(type, "要删哪个提醒呀？您说一下它的名字")
        }
        val hits = reminders.removeByTitle(type, title)
        if (hits.isEmpty()) {
            return failReminder(type, "没找到叫$title 的${rangeLabel(type)}，您再说一下名字好吗")
        }
        // 先删库再撤销闹钟：cancel 失败只记日志，不回滚已删记录（design §3.5.1-7）
        hits.forEach { hit -> hit.requestCode?.let { scheduler.cancel(it) } }
        val effectiveType = type ?: hits.first().type
        val speech = if (hits.size > 1) {
            "好，删掉了${hits.size}个叫$title 的${rangeLabel(effectiveType)}"
        } else {
            when (effectiveType) {
                ReminderStore.TYPE_MEDICATION -> "吃药的提醒已经去掉了"
                ReminderStore.TYPE_SCHEDULE -> "日程提醒已经删掉了"
                else -> "闹钟已经删掉了"
            }
        }
        return ToolExecutionResult(
            success = true,
            speech = speech,
            objectType = objectTypeOf(effectiveType)
        )
    }

    private fun failReminder(type: String?, speech: String): ToolExecutionResult =
        ToolExecutionResult(success = false, speech = speech, objectType = objectTypeOf(type))

    private fun textArg(args: JsonObject, name: String): String? =
        args.get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun rangeLabel(type: String?): String = when (type) {
        ReminderStore.TYPE_ALARM -> "闹钟"
        ReminderStore.TYPE_MEDICATION -> "吃药提醒"
        ReminderStore.TYPE_SCHEDULE -> "日程提醒"
        else -> "闹钟和提醒"
    }

    private fun typeLabel(type: String): String = rangeLabel(type)

    private fun objectTypeOf(type: String?): ObjectType = when (type) {
        ReminderStore.TYPE_ALARM -> ObjectType.REMINDER_ALARM
        ReminderStore.TYPE_MEDICATION -> ObjectType.REMINDER_MEDICATION
        ReminderStore.TYPE_SCHEDULE -> ObjectType.REMINDER_SCHEDULE
        else -> ObjectType.OTHER
    }
}