package com.alma.tool.executors

import android.content.Context
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.local.LocalAlarmScheduler
import com.alma.tool.local.ReminderStore
import com.alma.tool.ok
import com.google.gson.JsonObject

/**
 * 吃药提醒：统一走 [LocalAlarmScheduler]（R9-T2 收敛）。
 *
 * 此前自建 `AlarmManager` + `MedicationReminderReceiver`，与闹钟/日程是两套 `PendingIntent`，
 * 删除时无法统一撤销，会出现「库删了、到点仍响」。现复用同一调度器与 `requestCode`，
 * 到点文案由 `AlarmNotifyReceiver` 按 `type` 分发。
 */
class SetMedicationReminderExecutor(private val context: Context) : ToolExecutor {

    private val reminders = ReminderStore(context)
    private val scheduler = LocalAlarmScheduler(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val medicine = args.get("medicine")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return fail("您要提醒吃什么药呀？")
        val time = args.get("time")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return fail("您想几点吃药呀？")
        val parsed = parseHhMm(time) ?: return fail("您想几点吃药呀？")
        val frequency = args.get("frequency")?.takeIf { it.isJsonPrimitive }?.asString ?: "每天"

        val triggerAt = scheduler.nextTriggerAt(parsed.first, parsed.second)
        // requestCode 一并入库，删除提醒时据此精确撤销系统闹钟（R9-T2）
        val requestCode = "medication:$medicine:$time".hashCode()
        val scheduled = scheduler.schedule(
            requestCode = requestCode,
            type = ReminderStore.TYPE_MEDICATION,
            title = medicine,
            hour = parsed.first,
            minute = parsed.second
        )
        if (!scheduled) return fail("吃药提醒没能设上，您让家人帮您看看好吗？")
        reminders.add(ReminderStore.TYPE_MEDICATION, medicine, time, triggerAt, requestCode)
        return ok("好，$frequency $time 我提醒您吃$medicine")
    }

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