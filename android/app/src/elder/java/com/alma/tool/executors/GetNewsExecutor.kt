package com.alma.tool.executors

import com.alma.data.model.ChatMessageRequest
import com.alma.data.remote.AlmaApiService
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/**
 * 新闻：经后端摘要生成适老短句（复用 /chat/message 作摘要接口，返回一段口语新闻）。
 * 若后续新增专用 /life/news，仅需替换此处调用，执行器签名不变。
 */
class GetNewsExecutor(private val api: AlmaApiService) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val topic = args.get("topic")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        val prompt = if (topic.isNullOrEmpty()) {
            "请用一两句话，讲一条适合老人听的简短新闻，语气温和。"
        } else {
            "请用一两句话，讲一条适合老人听的简短新闻，主题是$topic，语气温和。"
        }
        return try {
            val reply = api.sendMessage(ChatMessageRequest(prompt, "text")).data
                ?: return fail("新闻暂时听不到，您过会儿再问我好吗？")
            ok(reply.replyText)
        } catch (e: Exception) {
            fail("新闻暂时听不到，您过会儿再问我好吗？")
        }
    }
}