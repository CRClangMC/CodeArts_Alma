package com.alma.tool.local

import android.content.ContentValues
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 健康数据存储（指标/数值/时间，按日回读）。 */
class HealthLogStore(context: Context) {

    private val helper = AlmaDbHelper(context.applicationContext)

    fun add(metric: String, value: String, measuredAt: String?) {
        helper.writableDatabase.insert(
            "health_logs",
            null,
            ContentValues().apply {
                put("metric", metric)
                put("value", value)
                put("measured_at", measuredAt)
                put("created_at", System.currentTimeMillis())
            }
        )
    }

    /** 今日已记录条目，形如「血压 130/85」。 */
    fun listToday(): List<String> {
        val dayPrefix = SimpleDateFormat("yyyy-MM-dd", Locale.SIMPLIFIED_CHINESE)
            .format(Date())
        val items = mutableListOf<String>()
        helper.readableDatabase.query(
            "health_logs",
            arrayOf("metric", "value", "created_at"),
            null,
            null,
            null,
            null,
            "created_at ASC"
        ).use { cursor ->
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.SIMPLIFIED_CHINESE)
            while (cursor.moveToNext()) {
                val created = cursor.getLong(2)
                if (fmt.format(Date(created)) == dayPrefix) {
                    items.add("${cursor.getString(0)} ${cursor.getString(1)}")
                }
            }
        }
        return items
    }
}