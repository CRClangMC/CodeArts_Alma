package com.alma.viewmodel

import com.alma.tool.ToolExecutionResult
import com.alma.tool.sha256Hex
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.math.BigDecimal
import java.util.UUID

/** 任务收束原因（R9-T5 / design §3.1.5-3）：确定性判定，不依赖模型话术。 */
enum class StopReason(val code: String) {
    MODEL_CONCLUDED("MODEL_CONCLUDED"),
    MAX_ROUNDS("MAX_ROUNDS"),
    TIMEOUT("TIMEOUT"),
    USER_INTERRUPTED("USER_INTERRUPTED"),
    ERROR("ERROR")
}

/**
 * 幂等键规范化（design §3.1.5-4）：
 * `toolName + canonical(argsJson)` —— 键按字典序、去掉 JSON 空白、字符串 trim、
 * 数字 `1`/`1.0` 归一、`null`/缺省视为不存在。作用域为单次任务会话。
 */
object ExecutionKey {

    fun of(toolName: String, argumentsJson: String): String =
        toolName.trim() + "|" + canonical(argumentsJson)

    fun canonical(argumentsJson: String): String {
        val raw = argumentsJson.trim()
        if (raw.isEmpty()) return "{}"
        val element = try {
            JsonParser.parseString(raw)
        } catch (_: Exception) {
            return raw
        }
        if (element == null || element.isJsonNull) return "{}"
        return canonicalize(element)
    }

    /** 幂等键短哈希：只用于日志与 tool.dup，不记录参数原文。 */
    fun hash(key: String): String = sha256Hex(key).take(16)

    private fun canonicalize(element: JsonElement): String = when {
        element.isJsonNull -> "null"
        element.isJsonObject -> {
            val obj = element.asJsonObject
            val entries = obj.entrySet()
                .filter { (_, v) -> v != null && !v.isJsonNull }
                .map { (k, v) -> k.trim() to v }
                .sortedBy { it.first }
            entries.joinToString(prefix = "{", postfix = "}", separator = ",") {
                JsonPrimitive(it.first).toString() + ":" + canonicalize(it.second)
            }
        }
        element.isJsonArray -> element.asJsonArray.joinToString(
            prefix = "[",
            postfix = "]",
            separator = ","
        ) { canonicalize(it) }
        element.isJsonPrimitive -> canonicalPrimitive(element.asJsonPrimitive)
        else -> element.toString()
    }

    private fun canonicalPrimitive(primitive: JsonPrimitive): String = when {
        primitive.isBoolean -> if (primitive.asBoolean) "true" else "false"
        primitive.isNumber -> normalizeNumber(primitive.asString)
        else -> JsonPrimitive(primitive.asString.trim()).toString()
    }

    private fun normalizeNumber(raw: String): String = try {
        BigDecimal(raw).stripTrailingZeros().toPlainString()
    } catch (_: Exception) {
        raw.trim()
    }
}

/**
 * 客户端任务编排器（R9-T5 / design §3.1.5）：**唯一编排点**。
 *
 * 职责：维护单次任务会话与轮次、按 [ExecutionKey] 去重、判定六类停止条件、
 * 托管看门狗；不写业务话术、不解析用户意图。纯 Kotlin/JVM 实现，便于单测。
 */
class TaskOrchestrator(
    private val maxToolRounds: Int = ENABLE_MAX_TOOL_ROUNDS,
    private val autoAdvance: Boolean = ENABLE_AUTO_ADVANCE,
    private val watchdogMs: Long = WATCHDOG_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    data class TaskHandle(val taskId: String, val userText: String, val inputType: String)

    data class ToolCall(val id: String, val name: String, val argumentsJson: String)

    sealed class NextAction {
        /** 非当前任务或已收束任务的迟到事件：直接丢弃，不驱动任何 UI/播报。 */
        object Ignore : NextAction()

        /** 需要执行本批工具调用；`round` 为模型流轮次（从 0 开始）。 */
        data class ExecuteTools(
            val taskId: String,
            val round: Int,
            val calls: List<ToolCall>
        ) : NextAction()

        /** 任务到此收束，不再执行工具、不再续写。 */
        data class Stop(val reason: StopReason) : NextAction()
    }

    sealed class ExecutionDecision {
        data class Run(val key: String, val keyHash: String) : ExecutionDecision()
        data class Reuse(
            val key: String,
            val keyHash: String,
            val result: ToolExecutionResult
        ) : ExecutionDecision()
    }

    data class Snapshot(
        val taskId: String?,
        val active: Boolean,
        val round: Int,
        val toolRounds: Int,
        val stopReason: StopReason?,
        val totalMs: Long,
        val dupCount: Int,
        val executionCount: Int
    )

    private var handle: TaskHandle? = null
    private var currentRound = 0
    private var toolRounds = 0
    private var stopReason: StopReason? = null
    private var startedAtMs = 0L
    private var stoppedAtMs = 0L
    private var paused = false
    private var dupCount = 0
    private var executionCount = 0
    private val executed = mutableMapOf<String, ToolExecutionResult>()

    @get:Synchronized
    val activeTaskId: String?
        get() = if (stopReason == null) handle?.taskId else null

    val maxRounds: Int
        get() = maxToolRounds

    val watchdogTimeoutMs: Long
        get() = watchdogMs

    @Synchronized
    fun isActiveTask(taskId: String): Boolean =
        taskId.isNotBlank() && stopReason == null && handle?.taskId == taskId

    /**
     * 开启一次新任务：生成 `task-{uuid}`、`round=0`，清空上一任务的幂等缓存；
     * 已有进行中任务先按 `USER_INTERRUPTED` 收束；空文本不发请求（返回 null）。
     */
    @Synchronized
    fun start(userText: String, inputType: String): TaskHandle? {
        val trimmed = userText.trim()
        if (trimmed.isEmpty()) return null
        if (stopReason == null && handle != null) {
            stop(StopReason.USER_INTERRUPTED)
        }
        val task = TaskHandle("task-" + UUID.randomUUID().toString(), trimmed, inputType)
        handle = task
        currentRound = 0
        toolRounds = 0
        stopReason = null
        startedAtMs = clock()
        stoppedAtMs = 0L
        paused = false
        dupCount = 0
        executionCount = 0
        executed.clear()
        return task
    }

    /**
     * 一轮模型流结束：按确定性规则决定「执行工具 / 收束 / 丢弃迟到事件」。
     *
     * - ① 本轮无 `tool_calls` → `MODEL_CONCLUDED`；
     * - ② 已到工具轮次数上限（`round >= MAX_TOOL_ROUNDS`）仍有 `tool_calls` → `MAX_ROUNDS`，本批不执行；
     * - ③ 超看门狗 → `TIMEOUT`；
     * - ④ 非当前任务迟到事件 → `Ignore`。
     */
    @Synchronized
    fun onStreamDone(taskId: String, calls: List<ToolCall>): NextAction {
        if (!isActiveTask(taskId)) return NextAction.Ignore
        if (isTimedOut()) {
            stop(StopReason.TIMEOUT)
            return NextAction.Stop(StopReason.TIMEOUT)
        }
        if (calls.isEmpty()) {
            stop(StopReason.MODEL_CONCLUDED)
            return NextAction.Stop(StopReason.MODEL_CONCLUDED)
        }
        if (currentRound >= maxToolRounds) {
            stop(StopReason.MAX_ROUNDS)
            return NextAction.Stop(StopReason.MAX_ROUNDS)
        }
        return NextAction.ExecuteTools(taskId, currentRound, calls)
    }

    /** 一轮工具执行完成：计入已执行轮次，并返回是否继续下一轮流式。 */
    @Synchronized
    fun onToolResults(
        taskId: String,
        round: Int,
        results: List<ToolExecutionResult>
    ): Boolean {
        if (!isActiveTask(taskId)) return false
        if (round != currentRound) return false
        toolRounds += 1
        return shouldContinue(taskId)
    }

    /** 是否再生成一轮：自动推进开启、任务仍活跃且未超时。 */
    @Synchronized
    fun shouldContinue(taskId: String): Boolean {
        if (!isActiveTask(taskId)) return false
        if (isTimedOut()) {
            stop(StopReason.TIMEOUT)
            return false
        }
        return autoAdvance
    }

    /** 进入下一模型流轮次；返回新轮次号，失败（已停止/超时/禁止续写）返回 null。 */
    @Synchronized
    fun beginNextRound(taskId: String): Int? {
        if (!isActiveTask(taskId)) return null
        if (isTimedOut()) {
            stop(StopReason.TIMEOUT)
            return null
        }
        if (!autoAdvance) return null
        currentRound += 1
        return currentRound
    }

    /**
     * 幂等判定：同一任务会话内同 `toolName + canonical(args)` 命中已执行记录时
     * 返回首次结果（不执行执行器）；否则返回 [ExecutionDecision.Run]。
     */
    @Synchronized
    fun decideExecution(
        taskId: String,
        toolName: String,
        argumentsJson: String
    ): ExecutionDecision {
        val key = ExecutionKey.of(toolName, argumentsJson)
        val keyHash = ExecutionKey.hash(key)
        if (!isActiveTask(taskId)) return ExecutionDecision.Run(key, keyHash)
        val cached = executed[key]
        if (cached != null) {
            dupCount += 1
            return ExecutionDecision.Reuse(key, keyHash, cached)
        }
        return ExecutionDecision.Run(key, keyHash)
    }

    /** 记录某次首次执行的结果（供同任务后续重复调用回填）。 */
    @Synchronized
    fun recordExecutionResult(
        taskId: String,
        key: String,
        result: ToolExecutionResult
    ): Boolean {
        if (!isActiveTask(taskId)) return false
        if (executed.containsKey(key)) return false
        executed[key] = result
        executionCount += 1
        return true
    }

    /**
     * 看门狗触发：仅当任务匹配、未暂停且确实到达预算时收束为 `TIMEOUT`；幂等。
     */
    @Synchronized
    fun onTimeout(taskId: String): StopReason? {
        if (!isActiveTask(taskId)) return null
        if (!isTimedOut()) return null
        stop(StopReason.TIMEOUT)
        return StopReason.TIMEOUT
    }

    /** 敏感动作等待用户确认期间暂停看门狗（人工等待不消耗 12s 预算）。 */
    @Synchronized
    fun pauseWatchdog(taskId: String): Boolean {
        if (!isActiveTask(taskId)) return false
        paused = true
        return true
    }

    /** 用户确认后恢复看门狗，并从此刻起重新计算 12s 预算。 */
    @Synchronized
    fun resumeWatchdog(taskId: String): Boolean {
        if (!isActiveTask(taskId)) return false
        paused = false
        startedAtMs = clock()
        return true
    }

    /** 收束任务（幂等）：首次调用生效并返回 true，重复调用返回 false。 */
    @Synchronized
    fun stop(reason: StopReason): Boolean {
        if (handle == null || stopReason != null) return false
        stopReason = reason
        stoppedAtMs = clock()
        paused = false
        return true
    }

    @Synchronized
    fun snapshot(): Snapshot {
        val totalMs = when {
            handle == null -> 0L
            stopReason != null -> (stoppedAtMs - startedAtMs).coerceAtLeast(0L)
            else -> elapsed()
        }
        return Snapshot(
            taskId = handle?.taskId,
            active = handle != null && stopReason == null,
            round = currentRound,
            toolRounds = toolRounds,
            stopReason = stopReason,
            totalMs = totalMs,
            dupCount = dupCount,
            executionCount = executionCount
        )
    }

    private fun elapsed(): Long =
        if (handle == null) 0L else (clock() - startedAtMs).coerceAtLeast(0L)

    private fun isTimedOut(): Boolean =
        !paused && stopReason == null && handle != null && elapsed() >= watchdogMs

    companion object {
        /** 工具执行轮次上限：达到后若模型仍给 tool_calls 则不再执行并以 MAX_ROUNDS 收束。 */
        const val ENABLE_MAX_TOOL_ROUNDS = 3

        /** 回退开关：置 false 时首轮工具执行后不再续写，直接播报卡片结论。 */
        const val ENABLE_AUTO_ADVANCE = true

        /** 单次任务总时长预算（毫秒），超时收束为 TIMEOUT。 */
        const val WATCHDOG_MS = 12_000L
    }
}