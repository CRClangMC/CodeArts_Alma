package com.alma.viewmodel

import android.app.Application
import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alma.data.model.ChatMessageReply
import com.alma.data.remote.ApiClient
import com.alma.data.remote.StreamClient
import com.alma.data.repository.ChatRepository
import com.alma.speech.AsrFinishReport
import com.alma.speech.AsrResultGate
import com.alma.speech.GateResult
import com.alma.speech.SpeechOutputCoordinator
import com.alma.speech.SpeechRecognizerManager
import com.alma.speech.StreamingTtsManager
import com.alma.speech.TtsSpeedProfile
import com.alma.system.GuardController
import com.alma.system.GuardTriggerEvaluator
import com.alma.system.SilenceMonitor
import com.alma.tool.ToolDispatcher
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolRegistry
import com.alma.util.ErrorMapper
import com.alma.util.TokenStore
import com.alma.util.VoicePrefs
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** 语音闭环状态机（spec 5.9 + R9-T5 工具执行态）。 */
enum class VoiceState { IDLE, RECORDING, RECOGNIZING, SENDING, TOOL_RUNNING, SPEAKING }

/** 对话消息（供 Compose StateFlow 驱动渲染）。`isAction` 用于工具执行动作卡片。 */
data class ChatUiMessage(
    val id: Long,
    val text: String,
    val isUser: Boolean,
    val streaming: Boolean = false,
    val isAction: Boolean = false
)

/** 语音结果回填事件（R9-T4）：由 ChatScreen 监听后写入输入框并聚焦。 */
data class VoicePrefill(val text: String, val seq: Long)

/**
 * 陪伴对话：文字 + 语音，流式增量渲染、按句播报、本地工具执行（S11）。
 * R9-T5 起，工具轮次推进、幂等与停止条件统一交由 [TaskOrchestrator] 判定。
 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val tokenStore = TokenStore(app)
    private val repo = ChatRepository(ApiClient.create(tokenStore))
    private val streamClient = StreamClient(tokenStore)
    private val tts = StreamingTtsManager(app)
    private val voicePrefs = VoicePrefs(app)
    private val dispatcher = ToolDispatcher(app, tokenStore)
    private val gson = Gson()
    private val guard = GuardController(app, viewModelScope)
    private val orchestrator = TaskOrchestrator(
        maxToolRounds = voicePrefs.toolMaxRounds,
        autoAdvance = voicePrefs.toolAutoAdvance
    )
    private var recognizer: SpeechRecognizerManager? = null
    private var silenceMonitor: SilenceMonitor? = null

    /** 本轮采集的有效能量块数（rms ≥ 静音阈值；采集线程写入，用原子计数）。 */
    private val energyBlocks = AtomicInteger(0)
    private var prefillSeq = 0L

    private var messageSeq = 0L
    private var streamingId = -1L
    private var pressStartMs = 0L
    private var lastUserContent = ""
    private var lastInputType = "text"
    private var currentTaskId = ""
    private var loggedTaskId: String? = null
    private var watchdogJob: Job? = null
    private var pendingConfirmContext: ToolDispatcher.ToolCallContext? = null

    /** R9-04：动作卡片播报协调（语义去重 + pending 挂起/释放）。 */
    private val speechOutput = SpeechOutputCoordinator()

    /** 消息级去重：同一条动作卡片（消息 id）只处理一次。 */
    private val spokenActionIds = mutableSetOf<Long>()
    private var pendingReleaseJob: Job? = null

    /** 已完成的用户回合数（工具二次续写不重复计数），用于 20 轮归档。 */
    private var roundCount = 0
    private var archiving = false

    /** 流式 tool_calls 分片累积器（按 index 累积 name/arguments）。 */
    private class ToolCallAcc(
        var id: String = "",
        var name: String = "",
        val args: StringBuilder = StringBuilder()
    )

    private val toolAcc = linkedMapOf<Int, ToolCallAcc>()

    private val _messages = MutableStateFlow(listOf(ChatUiMessage(nextId(), GREETING, false)))
    val messages: StateFlow<List<ChatUiMessage>> = _messages.asStateFlow()

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _hint = MutableStateFlow<String?>(null)
    val hint: StateFlow<String?> = _hint.asStateFlow()

    /** 回填输入框事件（R9-T4）：界面消费后调用 [consumePrefill] 清除。 */
    private val _prefill = MutableStateFlow<VoicePrefill?>(null)
    val prefill: StateFlow<VoicePrefill?> = _prefill.asStateFlow()

    private val _pendingConfirm = MutableStateFlow<ToolDispatcher.ConfirmPrompt?>(null)
    val pendingConfirm: StateFlow<ToolDispatcher.ConfirmPrompt?> = _pendingConfirm.asStateFlow()

    /** 大喇叭开关（VoicePrefs 持久化）：关闭后只显示文字、不出声。 */
    private val _speakEnabled = MutableStateFlow(voicePrefs.speakEnabled)
    val speakEnabled: StateFlow<Boolean> = _speakEnabled.asStateFlow()

    /** 播报语速档位（R9-05）：默认 1.70，三档 1.50/1.70/1.85，持久化在 VoicePrefs。 */
    private val _speechSpeed = MutableStateFlow(TtsSpeedProfile.SPEED_DEFAULT)
    val speechSpeed: StateFlow<Float> = _speechSpeed.asStateFlow()

    init {
        tts.muted = !voicePrefs.speakEnabled
        tts.onPreparing = { _hint.value = HINT_PREPARING }
        tts.onReady = { if (_hint.value == HINT_PREPARING) _hint.value = null }
        tts.onUnavailable = { _hint.value = "语音包没装好，咱们先看文字吧" }
        // R9-05：从偏好恢复语速档位（默认 1.70，越界回落）；R9-04：动作卡片事件只记脱敏统计
        TtsSpeedProfile.apply(voicePrefs.speechSpeed)
        _speechSpeed.value = TtsSpeedProfile.current
        speechOutput.onActionEvent = { event ->
            Log.i(
                TAG_TTS,
                "action_card actionId=${event.actionId ?: "-"} chars=${event.chars} " +
                    "result=${event.outcome.code}"
            )
        }
        // 大喇叭开着才准备模型：首次要下载 135MB，静音用户不浪费流量
        if (voicePrefs.speakEnabled) tts.prepare()
    }

    fun clearHint() {
        _hint.value = null
    }

    /** 大喇叭开关：关闭立即停播，之后只显示文字（正在推进的任务按用户打断收束）。 */
    fun setSpeakEnabled(enabled: Boolean) {
        voicePrefs.speakEnabled = enabled
        tts.muted = !enabled
        if (!enabled) {
            pendingReleaseJob?.cancel()
            pendingReleaseJob = null
            speechOutput.dropAllPending(SpeechOutputCoordinator.ActionOutcome.MUTED)
            tts.stop()
            interruptActiveTask()
            val state = _voiceState.value
            if (state == VoiceState.SENDING ||
                state == VoiceState.TOOL_RUNNING ||
                state == VoiceState.SPEAKING
            ) {
                setVoiceState(VoiceState.IDLE)
            }
        }
        _speakEnabled.value = enabled
    }

    /** 切换播报语速档位（R9-05）：1.50/1.70/1.85 三档持久化并立即生效，越界回落 1.70。 */
    fun setSpeechSpeed(speed: Float) {
        val normalized = TtsSpeedProfile.apply(speed)
        voicePrefs.speechSpeed = normalized
        _speechSpeed.value = normalized
        Log.i(TAG_TTS, "speed=%.2f current=%.2f".format(normalized, TtsSpeedProfile.current))
    }

    /** 退到后台：把当前对话归档到 RDS 并清空本地/Redis 上下文（spec 5.2.3）。 */
    fun onAppBackground() {
        if (archiving) return
        if (_messages.value.count { !it.isAction && it.text.isNotBlank() } <= 2) return
        archiveNow()
    }

    private fun maybeArchiveByRounds() {
        if (archiving || roundCount < ARCHIVE_ROUND_THRESHOLD) return
        archiveNow()
    }

    /** 归档：拼接对话 → 调接口提炼摘要 → 成功后清空本地消息，失败保留。 */
    private fun archiveNow() {
        if (archiving) return
        val dialog = _messages.value
            .filter { it.text.isNotBlank() && !it.isAction && !it.streaming }
            .joinToString("\n") { "${if (it.isUser) "用户" else "知叙"}：${it.text}" }
        if (dialog.isBlank()) return
        archiving = true
        viewModelScope.launch(Dispatchers.IO) {
            val archived = try {
                repo.archive(dialog)
                true
            } catch (e: Exception) {
                false
            }
            main {
                archiving = false
                if (archived) {
                    roundCount = 0
                    _messages.value = listOf(ChatUiMessage(nextId(), GREETING, false))
                    _hint.value = "聊了这么多，我都记在心里了"
                }
            }
        }
    }

    /** 按住说话开始：打断播报/当前任务 → 开始识别。 */
    fun startVoice() {
        Log.i("voice.asr", "startVoice state=${_voiceState.value}")
        if (_voiceState.value == VoiceState.SENDING) return
        pressStartMs = System.currentTimeMillis()
        energyBlocks.set(0)
        tts.stop()
        interruptActiveTask()
        _hint.value = null
        val rec = ensureRecognizer()
        silenceMonitor = SilenceMonitor(onAbnormal = { main { onSilenceAbnormal() } })
        rec.startListening()
    }

    /**
     * 进入聊天页后台预热语音引擎（R9-T3.6）：只加载 recognizer、不开麦、不提示。
     * 未授权麦克风时跳过，避免无意义的大模型加载。
     */
    fun prepareVoice() {
        if (ContextCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureRecognizer().prepareWarm()
    }

    private fun ensureRecognizer(): SpeechRecognizerManager =
        recognizer ?: SpeechRecognizerManager(
            getApplication(),
            onResult = { text -> onRecognized(text) },
            onError = { message ->
                setVoiceState(VoiceState.IDLE)
                _hint.value = message
            },
            onReady = {
                if (_hint.value == HINT_PREPARING_VOICE) _hint.value = null
                setVoiceState(VoiceState.RECORDING)
            },
            onEnd = {
                if (_voiceState.value == VoiceState.RECORDING) {
                    setVoiceState(VoiceState.RECOGNIZING)
                }
            },
            onRms = { rms ->
                if (rms >= GuardTriggerEvaluator.SILENCE_RMS_THRESHOLD) energyBlocks.incrementAndGet()
                silenceMonitor?.onRms(rms)
            },
            onPreparing = { _hint.value = HINT_PREPARING_VOICE },
            onFinish = { report -> onRecognizedReport(report) }
        ).also { recognizer = it }

    /** 松手：<300ms 判误触并取消；否则结束收音等待识别结果。 */
    fun stopVoice() {
        silenceMonitor?.reset()
        val duration = System.currentTimeMillis() - pressStartMs
        if (duration < 300L) {
            recognizer?.cancel()
            setVoiceState(VoiceState.IDLE)
            _hint.value = "按住说话，松手发送"
            return
        }
        setVoiceState(VoiceState.RECOGNIZING)
        recognizer?.stop()
    }

    /** 文字入口：打断当前任务，直接流式发送。 */
    fun sendText(content: String) {
        val text = content.trim()
        if (text.isEmpty()) return
        if (_hint.value == HINT_INCOMPLETE) _hint.value = null
        tts.stop()
        interruptActiveTask()
        if (interceptCritical(text)) return
        guard.onUserInteraction()
        appendUser(text)
        beginTask(text, "text")
    }

    /** 兼容旧 ChatActivity 的非流式调用（保留对外签名）。 */
    fun sendMessage(
        content: String,
        inputType: String = "text",
        onReply: (ChatMessageReply) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                onReply(repo.sendMessage(content, inputType))
            } catch (e: Exception) {
                onError(ErrorMapper.message(e))
            }
        }
    }

    /** 敏感动作确认结果回调：暂停中的任务在此恢复看门狗并继续推进/收束。 */
    fun confirmPending(confirmed: Boolean) {
        val prompt = _pendingConfirm.value ?: return
        val ctx = pendingConfirmContext
        _pendingConfirm.value = null
        pendingConfirmContext = null
        if (ctx == null || !orchestrator.isActiveTask(ctx.taskId)) {
            setVoiceState(VoiceState.IDLE)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (!orchestrator.resumeWatchdog(ctx.taskId)) return@launch
            startWatchdog(ctx.taskId)
            if (confirmed) {
                val started = System.currentTimeMillis()
                val result = dispatcher.dispatchConfirmed(prompt.toolName, prompt.argumentsJson, ctx)
                val duration = System.currentTimeMillis() - started
                orchestrator.recordExecutionResult(ctx.taskId, ctx.executionKey, result)
                Log.i(
                    "tool.exec",
                    "task_id=${ctx.taskId} round=${ctx.round} step=${ctx.step} " +
                        "tool=${prompt.toolName} status=${result.status} durationMs=$duration dup=false"
                )
                main {
                    if (orchestrator.isActiveTask(ctx.taskId)) {
                        val cardId = addActionCard(result)
                        speakActionCard(
                            actionId = cardId,
                            speech = result.speech,
                            dedupeKey = actionDedupeKey(result, prompt.toolName, prompt.argumentsJson),
                            holdPending = true
                        )
                    }
                }
                val goOn = orchestrator.onToolResults(ctx.taskId, ctx.round, listOf(result))
                main {
                    // 不续写时立即释放卡片语（兜底必读）；续写则由首个 delta / 超时决定
                    if (!goOn) playReleasedPending()
                    tts.finish()
                }
                if (!orchestrator.isActiveTask(ctx.taskId)) {
                    main {
                        setVoiceState(VoiceState.IDLE, ctx.taskId)
                        finishTaskLogs()
                    }
                    return@launch
                }
                if (goOn) {
                    val nextRound = orchestrator.beginNextRound(ctx.taskId)
                    if (nextRound == null) {
                        main {
                            setVoiceState(VoiceState.IDLE, ctx.taskId)
                            finishTaskLogs()
                        }
                        return@launch
                    }
                    val callsJson = gson.toJson(
                        listOf(
                            mapOf(
                                "id" to "call_confirm",
                                "name" to prompt.toolName,
                                "arguments" to prompt.argumentsJson
                            )
                        )
                    )
                    main {
                        if (orchestrator.isActiveTask(ctx.taskId)) {
                            startStream(
                                taskId = ctx.taskId,
                                content = lastUserContent,
                                inputType = lastInputType,
                                toolResult = result.speech,
                                appendPlaceholder = false,
                                toolCallsJson = callsJson
                            )
                        }
                    }
                } else {
                    main {
                        if (orchestrator.isActiveTask(ctx.taskId)) {
                            if (orchestrator.stop(StopReason.MODEL_CONCLUDED)) {
                                setVoiceState(VoiceState.IDLE, ctx.taskId)
                                finishTaskLogs()
                                maybeArchiveByRounds()
                            }
                        } else {
                            setVoiceState(VoiceState.IDLE, ctx.taskId)
                            finishTaskLogs()
                        }
                    }
                }
            } else {
                val result = dispatcher.cancel(prompt.toolName, prompt.argumentsJson, ctx)
                main {
                    if (orchestrator.isActiveTask(ctx.taskId)) {
                        // R9-04：取消结果同样走统一入口（不挂起，立即作为动作卡片朗读）
                        val cardId = addActionCard(result)
                        speakActionCard(
                            actionId = cardId,
                            speech = result.speech,
                            dedupeKey = actionDedupeKey(
                                result, prompt.toolName, prompt.argumentsJson
                            ),
                            holdPending = false,
                        )
                        tts.finish()
                    }
                }
                if (orchestrator.stop(StopReason.USER_INTERRUPTED)) {
                    main {
                        setVoiceState(VoiceState.IDLE, ctx.taskId)
                        finishTaskLogs()
                    }
                }
            }
        }
    }

    private fun onRecognized(text: String) {
        silenceMonitor?.reset()
        if (interceptCritical(text)) return
        guard.onUserInteraction()
        appendUser(text)
        beginTask(text, "voice")
    }

    /**
     * 识别收尾（R9-T4）：先过完整性闸门（只消费统计量），再决定自动发送还是回填待确认。
     *
     * - 完整且 `autoSendWhenComplete=true`：走原路径（直接发送，不增加确认步骤）；
     * - 完整但关闭自动发送：回填输入框待确认；
     * - 不完整：保留文本回填 + 聚焦 + 大字提示，**绝不自动发送**；日志不含转写原文。
     */
    private fun onRecognizedReport(report: AsrFinishReport) {
        silenceMonitor?.reset()
        val speechMs = energyBlocks.get() * AsrResultGate.BLOCK_MS
        when (val gate = AsrResultGate.evaluate(report, speechMs)) {
            is GateResult.Complete -> {
                val text = gate.text
                if (text.isBlank()) {
                    setVoiceState(VoiceState.IDLE)
                    _hint.value = "没听清，您再试一次或打字告诉我"
                    return
                }
                if (!voicePrefs.autoSendWhenComplete) {
                    prefill(text)
                    setVoiceState(VoiceState.IDLE)
                    return
                }
                if (interceptCritical(text)) return
                guard.onUserInteraction()
                appendUser(text)
                beginTask(text, "voice")
            }
            is GateResult.Incomplete -> {
                Log.w(
                    TAG,
                    "incomplete reason=${gate.reason.code} chars=${gate.text.length} speechMs=$speechMs"
                )
                setVoiceState(VoiceState.IDLE)
                _hint.value = HINT_INCOMPLETE
                if (gate.text.isNotBlank()) prefill(gate.text)
            }
        }
    }

    /** 回填输入框并请求聚焦（由 ChatScreen 监听 [prefill] 消费）。 */
    private fun prefill(text: String) {
        prefillSeq += 1
        _prefill.value = VoicePrefill(text, prefillSeq)
    }

    /** 界面已消费预填事件后清除，避免重组时重复覆盖用户输入。 */
    fun consumePrefill(seq: Long) {
        if (_prefill.value?.seq == seq) _prefill.value = null
    }

    /** 触发①双拦截：危急关键词精确命中 → 跳过常规对话，直连紧急服务（spec 5.13-2/4）。 */
    private fun interceptCritical(text: String): Boolean {
        GuardTriggerEvaluator.matchKeyword(text) ?: return false
        appendUser(text)
        guard.onUserInteraction()
        val speech = guard.triggerKeyword()
        handleCriticalSpeech(speech)
        return true
    }

    /** 触发③：按住说话连续静音 ≥10s 且未松手 → 异常预警（spec 5.13-6）。 */
    private fun onSilenceAbnormal() {
        if (_voiceState.value != VoiceState.RECORDING) return
        silenceMonitor?.reset()
        recognizer?.cancel()
        val speech = guard.triggerSilence()
        handleCriticalSpeech(speech)
    }

    private fun handleCriticalSpeech(speech: String) {
        val id = nextId()
        _messages.value = _messages.value + ChatUiMessage(
            id, speech, false, isAction = true
        )
        speakActionCard(
            actionId = id,
            speech = speech,
            dedupeKey = "OTHER:critical_guard:${ExecutionKey.hash(speech)}",
            holdPending = false
        )
        setVoiceState(VoiceState.IDLE)
    }

    private fun appendUser(text: String) {
        _messages.value = _messages.value + ChatUiMessage(nextId(), text, true)
    }

    /** 追加动作卡片并返回消息 id（供 [speakActionCard] 做消息级去重）。 */
    private fun addActionCard(result: ToolExecutionResult): Long {
        val id = nextId()
        _messages.value = _messages.value + ChatUiMessage(
            id, result.speech, false, isAction = true
        )
        return id
    }

    /**
     * 动作卡片统一播报入口（R9-04 / design §3.1.6）：executeTools / confirmPending /
     * handleCriticalSpeech 的 `isAction=true` 文本全部经此处，UI 不参与朗读决策。
     *
     * - 消息级：同一 actionId 只处理一次；
     * - 语义级：`objectType + toolName + canonicalArgs` 短哈希交协调器，同任务最多一次；
     * - muted：记 `result=muted`，不 feed、不申请音频焦点；
     * - holdPending：工具结论先挂起，等续写轮 delta（superseded）或无 delta/超时（released）。
     */
    private fun speakActionCard(
        actionId: Long,
        speech: String,
        dedupeKey: String,
        holdPending: Boolean
    ) {
        if (speech.isBlank()) return
        if (actionId in spokenActionIds) {
            Log.i(
                TAG_TTS,
                "action_card actionId=$actionId chars=${speech.length} " +
                    "result=${SpeechOutputCoordinator.ActionOutcome.DUP.code}"
            )
            return
        }
        spokenActionIds.add(actionId)
        when (val offer = speechOutput.offer(
            text = speech,
            type = SpeechOutputCoordinator.TYPE_ACTION_CARD,
            dedupeKey = dedupeKey,
            actionId = actionId,
            muted = !_speakEnabled.value,
            holdPending = holdPending
        )) {
            is SpeechOutputCoordinator.OfferResult.Skipped -> Unit
            is SpeechOutputCoordinator.OfferResult.Accepted -> {
                if (offer.queuedAsPending) {
                    schedulePendingRelease()
                } else {
                    // played 事件已由协调器回调记录，这里负责立即出声
                    tts.feed(speech, StreamingTtsManager.TYPE_ACTION_CARD)
                    tts.finish()
                }
            }
        }
    }

    /** 语义去重键：对象类型 + 工具名 + 规范参数短哈希（不落日志、不存参数原文）。 */
    private fun actionDedupeKey(
        result: ToolExecutionResult,
        toolName: String,
        argsJson: String
    ): String = "${result.objectType.name}:$toolName:" +
        ExecutionKey.hash(ExecutionKey.of(toolName, argsJson))

    /** 动作卡片挂起超时兜底：1500ms 内续写轮没有 delta 也要把卡片语读出来。 */
    private fun schedulePendingRelease() {
        if (pendingReleaseJob?.isActive == true) return
        pendingReleaseJob = viewModelScope.launch {
            delay(SpeechOutputCoordinator.PENDING_RELEASE_MS)
            main { playReleasedPending() }
        }
    }

    /** 释放并播放全部挂起卡片语（模型完成语缺失时的兜底，保证 R9-04 覆盖）。 */
    private fun playReleasedPending() {
        val released = speechOutput.releaseAllPending()
        if (released.isEmpty()) return
        if (!_speakEnabled.value) return
        for (item in released) {
            tts.feed(item.text, StreamingTtsManager.TYPE_ACTION_CARD)
        }
        tts.finish()
    }

    /** 开启一次新任务并向模型发出首轮流式请求。 */
    private fun beginTask(content: String, inputType: String) {
        val handle = orchestrator.start(content, inputType) ?: return
        // 新的任务作用域：清掉上次残留的动作 pending 与语义去重键（R9-04）
        speechOutput.reset()
        spokenActionIds.clear()
        currentTaskId = handle.taskId
        lastUserContent = handle.userText
        lastInputType = inputType
        loggedTaskId = null
        startWatchdog(handle.taskId)
        startStream(handle.taskId, handle.userText, inputType, appendPlaceholder = true)
    }

    private fun startStream(
        taskId: String,
        content: String,
        inputType: String,
        toolResult: String? = null,
        appendPlaceholder: Boolean = true,
        toolCallsJson: String? = null
    ) {
        lastUserContent = content
        lastInputType = inputType
        if (appendPlaceholder) roundCount += 1
        toolAcc.clear()
        val id = nextId()
        streamingId = id
        _messages.value = _messages.value + ChatUiMessage(id, "", false, streaming = true)
        setVoiceState(VoiceState.SENDING, taskId)
        val builder = StringBuilder()

        streamClient.start(
            content = content,
            inputType = inputType,
            toolsJson = ToolRegistry.toolsJson(),
            toolResult = toolResult,
            toolCallsJson = toolCallsJson,
            taskId = taskId,
            handlers = StreamClient.Handlers(
                onDelta = delta@{ delta ->
                    if (!orchestrator.isActiveTask(taskId)) return@delta
                    main {
                        if (!orchestrator.isActiveTask(taskId)) return@main
                        builder.append(delta)
                        updateStreaming(builder.toString(), id = id)
                        // 续写轮首个 delta 到达：模型既在给完成语，丢弃挂起卡片语（superseded）
                        speechOutput.onAssistantDelta()
                        tts.feed(delta, StreamingTtsManager.TYPE_DELTA)
                        setVoiceState(VoiceState.SPEAKING, taskId)
                    }
                },
                onToolCall = toolCall@{ calls ->
                    if (!orchestrator.isActiveTask(taskId)) return@toolCall
                    main {
                        if (orchestrator.isActiveTask(taskId)) accumulateToolCalls(calls)
                    }
                },
                onDone = done@{
                    if (!orchestrator.isActiveTask(taskId)) return@done
                    main { handleStreamDone(taskId, id, builder.toString(), content, inputType) }
                },
                onError = error@{ message ->
                    if (!orchestrator.isActiveTask(taskId)) return@error
                    main { handleStreamError(taskId, id, builder.toString(), message) }
                }
            )
        )
    }

    /** 一轮模型流结束：轮次推进/收束全部由编排器判定。 */
    private fun handleStreamDone(
        taskId: String,
        messageId: Long,
        fullText: String,
        content: String,
        inputType: String
    ) {
        if (!orchestrator.isActiveTask(taskId)) return
        val calls = snapshotToolCalls().mapIndexed { index, acc ->
            TaskOrchestrator.ToolCall(
                id = acc.id.ifBlank { "call_$index" },
                name = acc.name,
                argumentsJson = acc.args.toString()
            )
        }
        when (val action = orchestrator.onStreamDone(taskId, calls)) {
            TaskOrchestrator.NextAction.Ignore -> return
            is TaskOrchestrator.NextAction.Stop -> {
                if (fullText.isEmpty()) {
                    removeMessage(messageId)
                } else {
                    updateStreaming(fullText, streaming = false, id = messageId)
                }
                // 续写轮无 delta（pending 仍存活）→ 释放卡片语，兜底必读
                playReleasedPending()
                tts.finish()
                setVoiceState(VoiceState.IDLE, taskId)
                finishTaskLogs()
                maybeArchiveAfterStop()
            }
            is TaskOrchestrator.NextAction.ExecuteTools -> {
                if (fullText.isEmpty()) {
                    removeMessage(messageId)
                } else {
                    updateStreaming(fullText, streaming = false, id = messageId)
                }
                // 本轮无 delta 时先播上一轮工具结论；本轮有 delta 时 pending 已被 superseded
                playReleasedPending()
                tts.finish()
                toolAcc.clear()
                setVoiceState(VoiceState.TOOL_RUNNING, taskId)
                executeTools(action.taskId, action.round, action.calls, content, inputType)
            }
        }
    }

    /** 流式异常：温和话术 + 一次失败结论，不重试（ERROR 收束）。 */
    private fun handleStreamError(
        taskId: String,
        messageId: Long,
        partial: String,
        message: String
    ) {
        if (!orchestrator.isActiveTask(taskId)) return
        updateStreaming(
            if (partial.isEmpty()) message else partial,
            streaming = false,
            id = messageId
        )
        // 已执行动作的卡片语不因续写流报错而漏读：先兜底释放再收束
        playReleasedPending()
        tts.finish()
        orchestrator.stop(StopReason.ERROR)
        setVoiceState(VoiceState.IDLE, taskId)
        _hint.value = message
        finishTaskLogs()
    }

    private fun accumulateToolCalls(calls: List<Map<String, Any?>>) {
        for (call in calls) {
            val index = (call["index"] as? Number)?.toInt() ?: 0
            val acc = toolAcc.getOrPut(index) { ToolCallAcc() }
            (call["id"] as? String)?.takeIf { it.isNotBlank() }?.let { acc.id = it }
            val fn = call["function"] as? Map<*, *> ?: continue
            (fn["name"] as? String)?.let { acc.name += it }
            (fn["arguments"] as? String)?.let { acc.args.append(it) }
        }
    }

    private fun snapshotToolCalls(): List<ToolCallAcc> =
        toolAcc.values.filter { it.name.isNotBlank() }.map {
            ToolCallAcc(it.id, it.name, StringBuilder(it.args.toString()))
        }

    /**
     * 执行一批工具调用：执行前查 [ExecutionKey] 幂等缓存，命中则不执行执行器、
     * 仅回填首次结果并记 `tool.dup`；执行结果按任务会话记录并上报稳定回执。
     */
    private fun executeTools(
        taskId: String,
        round: Int,
        calls: List<TaskOrchestrator.ToolCall>,
        content: String,
        inputType: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val results = mutableListOf<ToolExecutionResult>()
            val summaryParts = mutableListOf<String>()
            for ((step, call) in calls.withIndex()) {
                if (!orchestrator.isActiveTask(taskId)) return@launch
                when (val decision = orchestrator.decideExecution(taskId, call.name, call.argumentsJson)) {
                    is TaskOrchestrator.ExecutionDecision.Reuse -> {
                        Log.i("tool.dup", "task_id=$taskId executionKeyHash=${decision.keyHash}")
                        Log.i(
                            "tool.exec",
                            "task_id=$taskId round=$round step=$step tool=${call.name} " +
                                "status=${decision.result.status} durationMs=0 dup=true"
                        )
                        results.add(decision.result)
                        if (summaryParts.none { it == decision.result.speech }) {
                            summaryParts.add(decision.result.speech)
                        }
                    }
                    is TaskOrchestrator.ExecutionDecision.Run -> {
                        val ctx = ToolDispatcher.ToolCallContext(
                            taskId = taskId,
                            round = round,
                            step = step,
                            executionKey = decision.key
                        )
                        val started = System.currentTimeMillis()
                        when (val outcome = dispatcher.dispatch(call.name, call.argumentsJson, ctx)) {
                            is ToolDispatcher.Outcome.Completed -> {
                                val duration = System.currentTimeMillis() - started
                                orchestrator.recordExecutionResult(taskId, decision.key, outcome.result)
                                Log.i(
                                    "tool.exec",
                                    "task_id=$taskId round=$round step=$step tool=${call.name} " +
                                        "status=${outcome.result.status} durationMs=$duration dup=false"
                                )
                                results.add(outcome.result)
                                if (summaryParts.none { it == outcome.result.speech }) {
                                    summaryParts.add(outcome.result.speech)
                                }
                                main {
                                    if (orchestrator.isActiveTask(taskId)) {
                                        // R9-04：统一入口，工具结论先挂起，等续写轮决定读卡片语还是模型完成语
                                        val cardId = addActionCard(outcome.result)
                                        speakActionCard(
                                            actionId = cardId,
                                            speech = outcome.result.speech,
                                            dedupeKey = actionDedupeKey(
                                                outcome.result, call.name, call.argumentsJson
                                            ),
                                            holdPending = true,
                                        )
                                    }
                                }
                            }
                            is ToolDispatcher.Outcome.NeedConfirm -> {
                                Log.i(
                                    "tool.exec",
                                    "task_id=$taskId round=$round step=$step tool=${call.name} " +
                                        "status=待确认 durationMs=${System.currentTimeMillis() - started} dup=false"
                                )
                                pendingConfirmContext = ctx
                                orchestrator.pauseWatchdog(taskId)
                                main {
                                    watchdogJob?.cancel()
                                    watchdogJob = null
                                    tts.finish()
                                    _pendingConfirm.value = outcome.prompt
                                    setVoiceState(VoiceState.IDLE, taskId)
                                }
                                return@launch
                            }
                        }
                    }
                }
            }
            if (!orchestrator.isActiveTask(taskId)) {
                main { tts.finish() }
                return@launch
            }
            val summary = summaryParts.joinToString("；")
            val goOn = orchestrator.onToolResults(taskId, round, results)
            main { tts.finish() }
            if (!orchestrator.isActiveTask(taskId)) {
                main {
                    setVoiceState(VoiceState.IDLE, taskId)
                    finishTaskLogs()
                }
                return@launch
            }
            if (goOn && summary.isNotBlank()) {
                val nextRound = orchestrator.beginNextRound(taskId)
                if (nextRound == null) {
                    main {
                        setVoiceState(VoiceState.IDLE, taskId)
                        finishTaskLogs()
                    }
                    return@launch
                }
                val callsJson = gson.toJson(
                    calls.map {
                        mapOf(
                            "id" to it.id,
                            "name" to it.name,
                            "arguments" to it.argumentsJson
                        )
                    }
                )
                main {
                    if (orchestrator.isActiveTask(taskId)) {
                        startStream(
                            taskId = taskId,
                            content = content,
                            inputType = inputType,
                            toolResult = summary,
                            appendPlaceholder = false,
                            toolCallsJson = callsJson
                        )
                    }
                }
            } else {
                main {
                    if (orchestrator.isActiveTask(taskId)) {
                        if (orchestrator.stop(StopReason.MODEL_CONCLUDED)) {
                            setVoiceState(VoiceState.IDLE, taskId)
                            finishTaskLogs()
                            maybeArchiveAfterStop()
                        }
                    } else {
                        setVoiceState(VoiceState.IDLE, taskId)
                        finishTaskLogs()
                    }
                }
            }
        }
    }

    /** 取消/打断当前进行中的任务（幂等）：取消流、清确认与挂起气泡，并记录 USER_INTERRUPTED。 */
    private fun interruptActiveTask() {
        // R9-04：打断立即清挂起卡片语与定时器，避免识别结果回来时突然冒出旧卡片
        pendingReleaseJob?.cancel()
        pendingReleaseJob = null
        speechOutput.dropAllPending(SpeechOutputCoordinator.ActionOutcome.SUPERSEDED)
        val taskId = orchestrator.activeTaskId
        if (taskId != null) {
            orchestrator.stop(StopReason.USER_INTERRUPTED)
            streamClient.cancel()
            _pendingConfirm.value = null
            pendingConfirmContext = null
            finalizeStreamingBubbleOnStop()
            finishTaskLogs()
        } else {
            streamClient.cancel()
            _pendingConfirm.value = null
            pendingConfirmContext = null
        }
    }

    /** 看门狗：任务总时长超预算 → 取消续写、播报已获结果并以 TIMEOUT 收束。 */
    private fun startWatchdog(taskId: String) {
        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch {
            delay(orchestrator.watchdogTimeoutMs)
            onWatchdog(taskId)
        }
    }

    private fun onWatchdog(taskId: String) {
        val reason = orchestrator.onTimeout(taskId) ?: return
        if (reason != StopReason.TIMEOUT) return
        streamClient.cancel()
        // 超时也要把已执行动作的结论读出来（R9-04 必读）
        playReleasedPending()
        tts.finish()
        finalizeStreamingBubbleOnStop()
        _pendingConfirm.value = null
        pendingConfirmContext = null
        setVoiceState(VoiceState.IDLE, taskId)
        finishTaskLogs()
    }

    /** 每个任务只记一条 `tool.task` 日志（含 task_id/rounds/stop_reason/totalMs，无参数原文）。 */
    private fun finishTaskLogs() {
        watchdogJob?.cancel()
        watchdogJob = null
        val snap = orchestrator.snapshot()
        val taskId = snap.taskId ?: return
        val reason = snap.stopReason ?: return
        if (loggedTaskId == taskId) return
        loggedTaskId = taskId
        Log.i(
            "tool.task",
            "task_id=$taskId rounds=${snap.toolRounds} stop_reason=${reason.code} " +
                "totalMs=${snap.totalMs} dup=${snap.dupCount}"
        )
    }

    private fun maybeArchiveAfterStop() {
        val reason = orchestrator.snapshot().stopReason
        if (reason == StopReason.MODEL_CONCLUDED || reason == StopReason.MAX_ROUNDS) {
            maybeArchiveByRounds()
        }
    }

    /** 停止时把仍在 streaming 的气泡定稿；空占位直接移除。 */
    private fun finalizeStreamingBubbleOnStop() {
        val id = streamingId
        if (id < 0) return
        val msg = _messages.value.firstOrNull { it.id == id } ?: return
        if (!msg.streaming) return
        if (msg.text.isEmpty()) {
            removeMessage(id)
        } else {
            _messages.value = _messages.value.map {
                if (it.id == id) it.copy(streaming = false) else it
            }
        }
    }

    private fun setVoiceState(
        state: VoiceState,
        taskId: String = orchestrator.activeTaskId ?: "-"
    ) {
        val from = _voiceState.value
        if (from == state) return
        _voiceState.value = state
        Log.i("voice.state", "from=${from.name} to=${state.name} task_id=$taskId")
    }

    private fun updateStreaming(
        text: String,
        streaming: Boolean = true,
        id: Long = streamingId
    ) {
        _messages.value = _messages.value.map {
            if (it.id == id) it.copy(text = text, streaming = streaming) else it
        }
    }

    private fun removeMessage(id: Long) {
        _messages.value = _messages.value.filterNot { it.id == id }
    }

    private fun main(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main.immediate) { block() }
    }

    private fun nextId(): Long {
        messageSeq += 1
        return messageSeq
    }

    override fun onCleared() {
        watchdogJob?.cancel()
        watchdogJob = null
        pendingReleaseJob?.cancel()
        pendingReleaseJob = null
        speechOutput.dropAllPending(SpeechOutputCoordinator.ActionOutcome.SUPERSEDED)
        streamClient.cancel()
        recognizer?.destroy()
        recognizer = null
        silenceMonitor = null
        tts.shutdown()
        super.onCleared()
    }

    companion object {
        private const val GREETING = "您好呀，我是知叙，想您了就聊聊天吧"

        /** 超过 20 轮自动归档，避免上下文无限增长（spec 5.2.3-2）。 */
        private const val ARCHIVE_ROUND_THRESHOLD = 20

        /** 首次离线语音模型下载时的提示（下载完成或失败即消失）。 */
        private const val HINT_PREPARING = "第一次用语音，正在准备声音，先看文字吧"

        /** 首次离线 ASR 模型下载时的提示。 */
        private const val HINT_PREPARING_VOICE = "第一次用语音，正在准备听话能力，先打字也行的"

        /** 日志标签与语音链路保持一致（只记统计量，不记转写原文）。 */
        private const val TAG = "voice.asr"

        /** 播报日志标签（动作卡片 result / 语速档位，只记统计量）。 */
        private const val TAG_TTS = "voice.tts"

        /** 识别不完整时的兜底提示（只含业务语言，无技术信息）。 */
        private const val HINT_INCOMPLETE = "可能有几个字没听全，您看要不要再说一遍"
    }
}