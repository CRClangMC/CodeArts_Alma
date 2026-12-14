package com.alma.tool

import android.content.Context
import com.alma.data.remote.AlmaApiService
import com.alma.data.remote.ApiClient
import com.alma.data.repository.EventRepository
import com.alma.tool.executors.AddVoiceMemoExecutor
import com.alma.tool.executors.CallFamilyExecutor
import com.alma.tool.executors.EmergencyCallExecutor
import com.alma.tool.executors.GetCurrentTimeExecutor
import com.alma.tool.executors.GetNewsExecutor
import com.alma.tool.executors.GetWeatherExecutor
import com.alma.tool.executors.LaunchAppExecutor
import com.alma.tool.executors.LogHealthExecutor
import com.alma.tool.executors.ManageReminderExecutor
import com.alma.tool.executors.ManageShoppingListExecutor
import com.alma.tool.executors.PlayMusicExecutor
import com.alma.tool.executors.SetAlarmExecutor
import com.alma.tool.executors.SetMedicationReminderExecutor
import com.alma.tool.executors.SetScheduleExecutor
import com.alma.tool.executors.TapByTextExecutor
import com.alma.tool.executors.ToggleFlashlightExecutor
import com.alma.util.TokenStore
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID

/**
 * 工具调度：注册表查找 → schema 校验 → 敏感动作确认 → 执行 → 回执上报（spec 5.11-5/6）。
 * 回执以 `client_event_id` 幂等（R9-T5 起为任务会话稳定键）；回执失败不影响主流程。
 */
class ToolDispatcher(context: Context, private val tokenStore: TokenStore) {

    private val appContext = context.applicationContext
    private val api: AlmaApiService = ApiClient.create(tokenStore)
    private val eventRepository = EventRepository(api)
    private val executors: Map<String, ToolExecutor> = buildExecutors(api)

    /** 敏感动作确认提示。 */
    data class ConfirmPrompt(
        val toolName: String,
        val argumentsJson: String,
        val message: String,
        val countdownSeconds: Int
    )

    /**
     * 工具调用上下文（R9-T5）：稳定 `client_event_id` 与幂等键均由任务会话提供，
     * `dispatch` / `dispatchConfirmed` / `cancel` 原样透传到上报层。
     */
    data class ToolCallContext(
        val taskId: String = "",
        val round: Int = 0,
        val step: Int = 0,
        val executionKey: String = ""
    ) {
        fun clientEventId(toolName: String): String = when {
            taskId.isNotBlank() -> stableClientEventId(taskId, round, step, toolName)
            executionKey.isNotBlank() -> "ex-" + sha256Hex(executionKey).take(24)
            else -> UUID.randomUUID().toString()
        }
    }

    sealed class Outcome {
        data class Completed(val result: ToolExecutionResult) : Outcome()
        data class NeedConfirm(val prompt: ConfirmPrompt) : Outcome()
    }

    suspend fun dispatch(
        name: String,
        argumentsJson: String,
        context: ToolCallContext = ToolCallContext()
    ): Outcome {
        val spec = ToolRegistry.spec(name)
            ?: return Outcome.Completed(fail("这个我暂时还不会，咱们换个法子好吗？"))
        val args = parse(argumentsJson)
            ?: return Outcome.Completed(fail("没太听明白，您再说一次好吗？"))

        val verdict = ToolSchemaValidator.validate(spec, args)
        if (!verdict.valid) {
            return Outcome.Completed(fail(verdict.message ?: "没太听明白，您再说一次好吗？"))
        }
        if (spec.sensitive) {
            return Outcome.NeedConfirm(
                ConfirmPrompt(
                    toolName = name,
                    argumentsJson = argumentsJson,
                    message = confirmMessage(name, args, spec.countdownSeconds),
                    countdownSeconds = spec.countdownSeconds
                )
            )
        }
        return Outcome.Completed(executeAndReport(spec.name, argumentsJson, args, context))
    }

    /** 用户确认后执行。 */
    suspend fun dispatchConfirmed(
        name: String,
        argumentsJson: String,
        context: ToolCallContext = ToolCallContext()
    ): ToolExecutionResult {
        val spec = ToolRegistry.spec(name) ?: return fail("这个我暂时还不会")
        val args = parse(argumentsJson) ?: return fail("没太听明白，您再说一次好吗？")
        return executeAndReport(spec.name, argumentsJson, args, context)
    }

    /** 用户取消：回执「取消」并给出温和说明。 */
    suspend fun cancel(
        name: String,
        argumentsJson: String,
        context: ToolCallContext = ToolCallContext()
    ): ToolExecutionResult {
        report(name, argumentsJson, "取消", context.clientEventId(name))
        return ToolExecutionResult(false, "好的，先不办了", "取消")
    }

    private suspend fun executeAndReport(
        name: String,
        argumentsJson: String,
        args: JsonObject,
        context: ToolCallContext
    ): ToolExecutionResult {
        val executor = executors[name]
            ?: return fail("这个我暂时还不会，咱们换个法子好吗？")
        val result = try {
            executor.execute(args)
        } catch (_: Exception) {
            fail("这个事儿没办成，您再试一次好吗？")
        }
        report(name, argumentsJson, result.status, context.clientEventId(name))
        return result
    }

    private suspend fun report(
        name: String,
        argumentsJson: String,
        status: String,
        clientEventId: String
    ) {
        try {
            val args = parse(argumentsJson) ?: JsonObject()
            eventRepository.reportToolCall(
                toolName = name,
                arguments = jsonToMap(args),
                resultStatus = status,
                clientEventId = clientEventId
            )
        } catch (_: Exception) {
            // 回执失败仅忽略，不掩盖主流程结果（服务端幂等可补发）
        }
    }

    private fun confirmMessage(name: String, args: JsonObject, countdown: Int): String {
        return when (name) {
            "emergency_call" -> {
                val target = args.get("number")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: args.get("contact")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "急救电话"
                "要帮您拨打$target 吗？$countdown 秒后自动拨打，按取消就不打。"
            }
            "call_family" -> {
                val member = args.get("member")?.takeIf { it.isJsonPrimitive }?.asString ?: "家人"
                "要帮您给$member 打电话吗？"
            }
            "tap_by_text" -> {
                val text = args.get("text")?.takeIf { it.isJsonPrimitive }?.asString ?: "这个按钮"
                "要帮您点一下「$text」吗？"
            }
            "launch_app" -> {
                val app = args.get("app")?.takeIf { it.isJsonPrimitive }?.asString ?: "这个应用"
                "要帮您打开$app 吗？"
            }
            else -> "要帮您办这件事吗？"
        }
    }

    private fun parse(json: String): JsonObject? = try {
        JsonParser.parseString(json.ifBlank { "{}" }).asJsonObject
    } catch (_: Exception) {
        null
    }

    private fun jsonToMap(obj: JsonObject): Map<String, Any?> =
        obj.entrySet().associate { (k, v) ->
            k to when {
                v.isJsonPrimitive -> v.asJsonPrimitive.let {
                    when {
                        it.isBoolean -> it.asBoolean
                        it.isNumber -> it.asNumber
                        else -> it.asString
                    }
                }
                v.isJsonArray -> v.asJsonArray.map { it.asString }
                else -> v.toString()
            }
        }

    private fun buildExecutors(api: AlmaApiService): Map<String, ToolExecutor> = mapOf(
        "set_alarm" to SetAlarmExecutor(appContext),
        "manage_shopping_list" to ManageShoppingListExecutor(appContext),
        "manage_reminder" to ManageReminderExecutor(appContext),
        "set_medication_reminder" to SetMedicationReminderExecutor(appContext),
        "emergency_call" to EmergencyCallExecutor(appContext),
        "get_weather" to GetWeatherExecutor(api),
        "get_current_time" to GetCurrentTimeExecutor(api),
        "get_news" to GetNewsExecutor(api),
        "log_health" to LogHealthExecutor(appContext),
        "play_music" to PlayMusicExecutor(appContext),
        "set_schedule" to SetScheduleExecutor(appContext),
        "call_family" to CallFamilyExecutor(appContext),
        "toggle_flashlight" to ToggleFlashlightExecutor(appContext),
        "add_voice_memo" to AddVoiceMemoExecutor(appContext),
        "tap_by_text" to TapByTextExecutor(appContext),
        "launch_app" to LaunchAppExecutor(appContext)
    )

    companion object {
        private const val MAX_EVENT_ID_LEN = 64

        /**
         * 稳定回执幂等键 `"{taskId}:{round}:{step}:{toolName}"`（design §3.1.5-4）。
         * 超过后端 `client_event_id` 64 字符上限时，仅对工具名取 SHA-256 前 8 位，
         * 保持同一任务/轮次/步骤/工具映射稳定，且不扩大后端契约。
         */
        fun stableClientEventId(taskId: String, round: Int, step: Int, toolName: String): String {
            val raw = "$taskId:$round:$step:$toolName"
            if (raw.length <= MAX_EVENT_ID_LEN) return raw
            val shortTool = sha256Hex(toolName).take(8)
            return "$taskId:$round:$step:$shortTool"
        }
    }
}