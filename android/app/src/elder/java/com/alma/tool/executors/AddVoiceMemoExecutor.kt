package com.alma.tool.executors

import android.content.Context
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.alma.tool.local.VoiceMemoStore
import com.google.gson.JsonObject

/** 语音备忘：保存内容并回读（本地 SQLite）。 */
class AddVoiceMemoExecutor(context: Context) : ToolExecutor {

    private val store = VoiceMemoStore(context)

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val content = args.get("content")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (content.isEmpty()) return fail("您要记什么呀？")
        store.add(content)
        val latest = store.latest() ?: content
        return ok("记好了，您说的是：$latest")
    }
}