package com.alma.tool.local

import android.content.ContentValues
import android.content.Context

/** 买菜清单条目：`id` 来自数据库主键，保证列表 key 唯一（R9-T1 根因修复）。 */
data class ShoppingEntry(val id: Long, val text: String)

/** 新增结果：`added` 是否真正插入，`existed` 是否因同名条目已存在而跳过。 */
data class AddOutcome(val added: Boolean, val existed: Boolean)

/**
 * 条目文本规范化：`null` / 全空白返回 `null`，否则去除首尾空白。
 * 抽为纯函数，便于在无 Robolectric 的环境下做 JVM 单测。
 */
internal fun normalizeItem(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

/** 买菜清单存储（add/remove/list）。写入幂等，列表按主键结构化返回。 */
class ShoppingListStore(context: Context) {

    private val helper = AlmaDbHelper(context.applicationContext)

    /** 幂等新增：空文本不插入；同名条目已存在则返回 existed=true。 */
    fun add(item: String): AddOutcome {
        val text = normalizeItem(item) ?: return AddOutcome(added = false, existed = false)
        val db = helper.writableDatabase
        val existed = db.query(
            "shopping_list",
            arrayOf("id"),
            "item = ?",
            arrayOf(text),
            null,
            null,
            null
        ).use { it.moveToFirst() }
        if (existed) return AddOutcome(added = false, existed = true)
        db.insert(
            "shopping_list",
            null,
            ContentValues().apply {
                put("item", text)
                put("created_at", System.currentTimeMillis())
            }
        )
        return AddOutcome(added = true, existed = false)
    }

    /** 按文本删除全部同名条目（工具层按名称删除时使用）。 */
    fun remove(item: String): Int = helper.writableDatabase.delete(
        "shopping_list",
        "item = ?",
        arrayOf(item)
    )

    /** 按主键精确删除一条，返回受影响行数（0 或 1）。 */
    fun removeById(id: Long): Int = helper.writableDatabase.delete(
        "shopping_list",
        "id = ?",
        arrayOf(id.toString())
    )

    /**
     * 结构化列表：过滤空串 / NULL，按创建时间升序（相同时间再按 id 保证稳定）。
     * 数据库异常向上抛出，由 UI 转为人话错误态，不在存储层吞掉。
     */
    fun list(): List<ShoppingEntry> {
        val items = mutableListOf<ShoppingEntry>()
        helper.readableDatabase.query(
            "shopping_list",
            arrayOf("id", "item"),
            null,
            null,
            null,
            null,
            "created_at ASC, id ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = if (cursor.isNull(1)) null else cursor.getString(1)
                val text = raw?.trim()
                if (!text.isNullOrEmpty()) {
                    items.add(ShoppingEntry(cursor.getLong(0), text))
                }
            }
        }
        return items
    }

    /** 兼容旧调用：仅返回文本列表。 */
    fun listTexts(): List<String> = list().map { it.text }
}