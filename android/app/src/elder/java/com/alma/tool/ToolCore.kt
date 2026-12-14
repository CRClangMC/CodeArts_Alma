package com.alma.tool

import com.google.gson.JsonObject
import java.security.MessageDigest

/** 稳定哈希（SHA-256 十六进制）：用于幂等键与回执日志脱敏，不记录原文参数（R9-T5）。 */
internal fun sha256Hex(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = CharArray(bytes.size * 2)
    val digits = "0123456789abcdef"
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        hex[i * 2] = digits[v shr 4]
        hex[i * 2 + 1] = digits[v and 0x0F]
    }
    return String(hex)
}

/** 工具操作的对象类型：供编排层判定「任务是否真的完成」（R9-T2 引入，T5 消费）。 */
enum class ObjectType {
    SHOPPING_ITEM,
    REMINDER_ALARM,
    REMINDER_MEDICATION,
    REMINDER_SCHEDULE,
    OTHER
}

/** 工具执行结果：`status` 取值与后端 ToolResultStatus 一致（成功/失败/取消）。 */
data class ToolExecutionResult(
    val success: Boolean,
    val speech: String,
    val status: String = if (success) "成功" else "失败",
    /** 默认 `OTHER`：既有执行器无需改动即可编译（向后兼容）。 */
    val objectType: ObjectType = ObjectType.OTHER
)

/** 工具参数声明（用于生成严格 JSON Schema）。 */
data class ToolParam(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String = "",
    val enumValues: List<String>? = null
)

/** 12 个本地工具之一。 */
data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ToolParam>,
    /** 缺参追问话术，如「几点叫您」。 */
    val askHint: String,
    /** 敏感动作需二次确认/倒计时。 */
    val sensitive: Boolean = false,
    /** >0 表示倒计时自动执行；0 表示需手动确认。 */
    val countdownSeconds: Int = 0
) {
    /** 转为 OpenAI 兼容的 tools 声明（后端原样透传）。 */
    fun toOpenAiTool(): Map<String, Any?> {
        val properties = params.associate { p ->
            p.name to buildMap<String, Any?> {
                put("type", p.type)
                if (p.description.isNotEmpty()) put("description", p.description)
                p.enumValues?.let { put("enum", it) }
            }
        }
        return mapOf(
            "type" to "function",
            "function" to mapOf(
                "name" to name,
                "description" to description,
                "parameters" to mapOf(
                    "type" to "object",
                    "properties" to properties,
                    "required" to params.filter { it.required }.map { it.name }
                )
            )
        )
    }
}

/** 单个工具执行器。 */
interface ToolExecutor {
    suspend fun execute(args: JsonObject): ToolExecutionResult
}

fun ok(speech: String): ToolExecutionResult = ToolExecutionResult(true, speech)

fun fail(speech: String): ToolExecutionResult = ToolExecutionResult(false, speech, "失败")