package com.alma.data.remote

import com.alma.util.ErrorMapper
import com.alma.util.TokenStore
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * SSE 流式对话客户端（spec 5.8.3-2、5.9.3-4）。
 *
 * 以 OkHttp 发起 `POST api/v1/chat/stream`，逐行解析 `event:` / `data:`，
 * 回调 [Handlers]；读超时放宽至 30s；网络中断回调 onError 且调用方不得重复朗读已播句。
 * 回调运行在 OkHttp 线程，调用方需自行切主线程。
 */
class StreamClient(private val tokenStore: TokenStore) {

    data class Handlers(
        val onDelta: (String) -> Unit,
        val onToolCall: (List<Map<String, Any?>>) -> Unit,
        val onDone: (String?) -> Unit,
        val onError: (String) -> Unit
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()
    private var current: Call? = null

    fun start(
        content: String,
        inputType: String = "text",
        toolsJson: String? = null,
        toolResult: String? = null,
        toolCallsJson: String? = null,
        taskId: String? = null,
        handlers: Handlers
    ) {
        cancel()
        // R9-T5：task_id 仅用于后端日志关联；缺省时本地生成，契约向后兼容
        val resolvedTaskId = taskId?.takeIf { it.isNotBlank() }
            ?: ("task-" + UUID.randomUUID().toString())
        val payload = JsonObject().apply {
            addProperty("content", content)
            addProperty("input_type", inputType)
            addProperty("task_id", resolvedTaskId)
            if (!toolsJson.isNullOrBlank()) {
                add("tools", JsonParser.parseString(toolsJson))
            }
            if (!toolResult.isNullOrBlank()) {
                addProperty("tool_result", toolResult)
            }
            if (!toolCallsJson.isNullOrBlank()) {
                add("tool_calls", JsonParser.parseString(toolCallsJson))
            }
        }
        val bodyJson = gson.toJson(payload)
        val request = Request.Builder()
            .url(ApiClient.baseUrl + "api/v1/chat/stream")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "text/event-stream")
            .apply {
                tokenStore.getToken()?.takeIf { it.isNotBlank() }?.let {
                    header("Authorization", "Bearer $it")
                }
            }
            .build()

        val call = client.newCall(request)
        current = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) handlers.onError(ErrorMapper.message(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful || resp.body == null) {
                        handlers.onError(httpMessage(resp.code))
                        return
                    }
                    parseSse(resp, handlers)
                }
            }
        })
    }

    /** 主动取消（退出页面/新一轮输入）。 */
    fun cancel() {
        current?.cancel()
        current = null
    }

    private fun parseSse(response: Response, handlers: Handlers) {
        val source = response.body!!.source()
        var event = ""
        val data = StringBuilder()
        try {
            while (true) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.isEmpty() -> {
                        dispatch(event, data.toString(), handlers)
                        event = ""
                        data.setLength(0)
                    }
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                }
            }
            if (event.isNotEmpty() || data.isNotEmpty()) {
                dispatch(event, data.toString(), handlers)
            }
        } catch (e: IOException) {
            if (!response.request.url.toString().isEmpty()) {
                handlers.onError(ErrorMapper.message(e))
            }
        }
    }

    private fun dispatch(event: String, rawData: String, handlers: Handlers) {
        if (event.isEmpty() || rawData.isEmpty()) return
        try {
            val obj = JsonParser.parseString(rawData).asJsonObject
            when (event) {
                "delta" -> handlers.onDelta(obj.get("delta")?.asString ?: "")
                "tool_call" -> {
                    val type = object : TypeToken<List<Map<String, Any?>>>() {}.type
                    val calls: List<Map<String, Any?>> =
                        gson.fromJson(obj.get("tool_calls"), type) ?: emptyList()
                    handlers.onToolCall(calls)
                }
                "done" -> handlers.onDone(obj.get("trace_id")?.asString)
                "error" -> handlers.onError(
                    obj.get("message")?.asString ?: ErrorMapper.GENERIC
                )
            }
        } catch (e: Exception) {
            // 坏帧丢弃但记录，不中断整条流
            handlers.onError(ErrorMapper.GENERIC)
        }
    }

    private fun httpMessage(code: Int): String = when (code) {
        401 -> ErrorMapper.LOGIN_EXPIRED
        403 -> ErrorMapper.FORBIDDEN
        else -> ErrorMapper.GENERIC
    }
}