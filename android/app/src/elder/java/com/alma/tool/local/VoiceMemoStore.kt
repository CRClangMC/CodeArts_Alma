package com.alma.tool.local

import android.content.ContentValues
import android.content.Context

/** 语音备忘存储（内容 + 最新回读）。 */
class VoiceMemoStore(context: Context) {

    private val helper = AlmaDbHelper(context.applicationContext)

    fun add(content: String) {
        helper.writableDatabase.insert(
            "voice_memos",
            null,
            ContentValues().apply {
                put("content", content)
                put("created_at", System.currentTimeMillis())
            }
        )
    }

    /** 最近一条备忘；无则 null。 */
    fun latest(): String? {
        helper.readableDatabase.query(
            "voice_memos",
            arrayOf("content"),
            null,
            null,
            null,
            null,
            "created_at DESC",
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }
}