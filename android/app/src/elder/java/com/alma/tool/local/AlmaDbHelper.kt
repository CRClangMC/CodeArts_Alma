package com.alma.tool.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log

/** 工具本地存储（轻量 SQLiteOpenHelper，不引入重量依赖；带版本号可升级）。 */
class AlmaDbHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        createShoppingList(db)
        createHealthLogs(db)
        createVoiceMemos(db)
        createReminders(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 版本演进在此按 oldVersion → newVersion 逐步迁移，避免丢数据
        if (oldVersion < 2) {
            createReminders(db)
        }
        if (oldVersion < 3) {
            migrateToV3(db)
        }
    }

    /**
     * v3（R9-T1/T2 共用，可重入）：
     * ① 清理买菜清单里的空串/空白条目（不改重复行、不建唯一索引，避免误删用户数据）；
     * ② 为 reminders 补 request_code 列（删除时用于精确取消系统闹钟，已存在则跳过）。
     * 单步失败只记日志、不阻塞启动；不用异常掩盖历史数据问题。
     */
    private fun migrateToV3(db: SQLiteDatabase) {
        try {
            db.execSQL("DELETE FROM shopping_list WHERE TRIM(COALESCE(item,'')) = ''")
        } catch (e: Exception) {
            Log.w(TAG, "v3 清理空条目失败: ${e.javaClass.simpleName}")
        }
        try {
            createReminders(db)
            ensureColumn(db, "reminders", "request_code", "request_code INTEGER")
        } catch (e: Exception) {
            Log.w(TAG, "v3 补 request_code 失败: ${e.javaClass.simpleName}")
        }
    }

    /** SQLite 无 ADD COLUMN IF NOT EXISTS：先查 PRAGMA，缺列再补。 */
    private fun ensureColumn(db: SQLiteDatabase, table: String, column: String, ddl: String) {
        val exists = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            var found = false
            while (c.moveToNext()) {
                if (c.getString(1) == column) {
                    found = true
                    break
                }
            }
            found
        }
        if (!exists) db.execSQL("ALTER TABLE $table ADD COLUMN $ddl")
    }

    private fun createShoppingList(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS shopping_list(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "item TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    private fun createHealthLogs(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS health_logs(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "metric TEXT NOT NULL, " +
                "value TEXT NOT NULL, " +
                "measured_at TEXT, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    private fun createVoiceMemos(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS voice_memos(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "content TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    /** v2：闹钟/吃药/日程统一落库，供「我的备忘清单」读取（此前只写系统闹钟，无数据源）。 */
    private fun createReminders(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS reminders(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "type TEXT NOT NULL, " +
                "title TEXT NOT NULL, " +
                "time_text TEXT NOT NULL, " +
                "trigger_at INTEGER, " +
                "request_code INTEGER, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    companion object {
        private const val DB_NAME = "alma_tool.db"
        private const val VERSION = 3
        private const val TAG = "alma.db"
    }
}