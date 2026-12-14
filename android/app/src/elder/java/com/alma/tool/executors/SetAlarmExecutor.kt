package com.alma.tool.executors

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.local.LocalAlarmScheduler
import com.alma.tool.local.ReminderStore
import com.alma.tool.ok
import com.google.gson.JsonObject

/** 闹钟：本地 AlarmManager 精确响铃 + 落库；系统时钟 App 仅作可选双保险。 */
class SetAlarmExecutor(private val context: Context) : ToolExecutor {

    private val reminders = ReminderStore(context)
    private val scheduler = LocalAlarmScheduler(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val time = args.get("time")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return fail("您想几点叫您呀？")
        val parsed = parseHhMm(time) ?: return fail("您想几点叫您呀？")
        val label = args.get("label")?.takeIf { it.isJsonPrimitive }?.asString ?: "闹钟"
        val triggerAt = scheduler.nextTriggerAt(parsed.first, parsed.second)
        // requestCode 一并入库，删除提醒时据此精确撤销系统闹钟（R9-T2）
        val requestCode = "alarm:$label:$time".hashCode()
        val scheduled = scheduler.schedule(
            requestCode = requestCode,
            type = ReminderStore.TYPE_ALARM,
            title = label,
            hour = parsed.first,
            minute = parsed.second
        )
        if (!scheduled) return fail("闹钟没能设上，您让家人帮您看看好吗？")
        openSystemClock(parsed, label)
        reminders.add(ReminderStore.TYPE_ALARM, label, time, triggerAt, requestCode)
        return ok("好嘞，$time 叫您，到点我会响铃提醒您")
    }

    /** 顺带登记到系统时钟（部分机型双保险）；无对应 Activity 时跳过，不影响本地闹铃。 */
    private fun openSystemClock(parsed: Pair<Int, Int>, label: String) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, parsed.first)
            putExtra(AlarmClock.EXTRA_MINUTES, parsed.second)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // 机型无系统时钟 Activity：本地 AlarmManager 已生效，无需兜底提示
        }
    }

    /** 解析 HH:mm，兼容「15:00」「下午3:00」。返回 (hour, minute)。 */
    private fun parseHhMm(raw: String): Pair<Int, Int>? {
        val text = raw.trim()
        val pm = text.contains("下午") || text.contains("晚上")
        val am = text.contains("上午") || text.contains("早上")
        val digits = text.replace(Regex("[^0-9:]"), "")
        val parts = digits.split(":")
        val hour0 = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (minute !in 0..59) return null
        var hour = hour0
        if (pm && hour in 1..11) hour += 12
        if (am && hour == 12) hour = 0
        if (hour !in 0..23) return null
        return hour to minute
    }
}