package com.alma.tool.executors

import android.content.Context
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.alma.tool.local.ShoppingListStore
import com.google.gson.JsonObject

/** 买菜清单：增/删/查 + 语音回读（本地 SQLite）。 */
class ManageShoppingListExecutor(context: Context) : ToolExecutor {

    private val store = ShoppingListStore(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val action = args.get("action")?.takeIf { it.isJsonPrimitive }?.asString ?: "list"
        val item = args.get("item")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        return when (action) {
            "add" -> {
                if (item.isEmpty()) return fail("您要往清单里加什么呀？")
                val outcome = store.add(item)
                when {
                    outcome.added -> ok("好，清单里加上$item 了")
                    outcome.existed -> ok("清单里已经有$item 了，我记着呢")
                    else -> fail("您要往清单里加什么呀？")
                }
            }
            "remove" -> {
                if (item.isEmpty()) return fail("您要把什么从清单里去掉呀？")
                val removed = store.remove(item)
                if (removed > 0) ok("好，$item 从清单里去掉了") else fail("清单里没找到$item")
            }
            else -> {
                val items = store.listTexts()
                if (items.isEmpty()) {
                    ok("清单还是空的，您想买什么就告诉我")
                } else {
                    ok("清单里有：${items.joinToString("、")}")
                }
            }
        }
    }
}