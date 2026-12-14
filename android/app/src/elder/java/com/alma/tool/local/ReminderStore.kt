package com.alma.tool.local

import android.content.ContentValues
import android.content.Context

/**
 * 提醒存储（v3）：闹钟 / 吃药 / 日程统一落库，供「我的备忘清单」展示与工具层删除。
 *
 * R9-T2：`requestCode` 一并入库，删除时才能精确撤销 `AlarmManager` 里的待触发闹钟；
 * 定位规则抽为纯函数 [filterReminders]（精确优先 → 包含匹配），便于无 Robolectric 的 JVM 单测。
 */
class ReminderStore(context: Context) {

    private val helper = AlmaDbHelper(context.applicationContext)

    data class Reminder(
        val id: Long,
        val type: String,
        val title: String,
        val timeText: String,
        val triggerAt: Long?,
        val requestCode: Int? = null
    )

    fun add(
        type: String,
        title: String,
        timeText: String,
        triggerAt: Long?,
        requestCode: Int? = null
    ): Long = helper.writableDatabase.insert(
        "reminders",
        null,
        ContentValues().apply {
            put("type", type)
            put("title", title)
            put("time_text", timeText)
            put("trigger_at", triggerAt)
            put("request_code", requestCode)
            put("created_at", System.currentTimeMillis())
        }
    )

    /** 按下次触发时间升序；无明确时间的排在最后，再按创建时间倒序（新的在上）。`type` 为空表示全部。 */
    fun list(type: String? = null): List<Reminder> {
        val where = if (type == null) null else "type = ?"
        val args = if (type == null) null else arrayOf(type)
        val items = mutableListOf<Reminder>()
        helper.readableDatabase.query(
            "reminders",
            arrayOf("id", "type", "title", "time_text", "trigger_at", "request_code"),
            where,
            args,
            null,
            null,
            "CASE WHEN trigger_at IS NULL THEN 1 ELSE 0 END ASC, trigger_at ASC, created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val triggerAt = if (cursor.isNull(4)) null else cursor.getLong(4)
                val requestCode = if (cursor.isNull(5)) null else cursor.getInt(5)
                items.add(
                    Reminder(
                        id = cursor.getLong(0),
                        type = cursor.getString(1),
                        title = cursor.getString(2),
                        timeText = cursor.getString(3),
                        triggerAt = triggerAt,
                        requestCode = requestCode
                    )
                )
            }
        }
        return items
    }

    fun delete(id: Long): Int = helper.writableDatabase.delete(
        "reminders",
        "id = ?",
        arrayOf(id.toString())
    )

    /** 按名称定位：先精确匹配，未命中再包含匹配；`type` 为空表示不限类型。 */
    fun findByTitle(type: String?, title: String): List<Reminder> =
        filterReminders(list(type), title)

    /** 删除全部同名提醒并返回被删条目（供调用方逐条取消系统闹钟）。 */
    fun removeByTitle(type: String?, title: String): List<Reminder> {
        val hits = findByTitle(type, title)
        hits.forEach { delete(it.id) }
        return hits
    }

    companion object {
        const val TYPE_ALARM = "alarm"
        const val TYPE_MEDICATION = "medication"
        const val TYPE_SCHEDULE = "schedule"
    }
}

/**
 * 提醒定位规则（纯函数）：
 * ① 名称去首尾空白后精确相等优先，命中即返回该组（避免「吃药」误删「早上吃药」）；
 * ② 精确无命中时退回包含匹配（支持老人只说关键词）；
 * ③ 空名称不匹配任何条目，避免「删掉」一句话把全部提醒删光。
 */
internal fun filterReminders(
    all: List<ReminderStore.Reminder>,
    title: String
): List<ReminderStore.Reminder> {
    val query = title.trim()
    if (query.isEmpty()) return emptyList()
    val exact = all.filter { it.title.trim() == query }
    if (exact.isNotEmpty()) return exact
    return all.filter { it.title.trim().contains(query, ignoreCase = true) }
}