package com.alma.speech

/**
 * 播报输出协调器（R9-04 / R9-05 / design §3.1.6）：纯 Kotlin，可注入时钟做 JVM 单测。
 *
 * - 动作卡片默认挂起（pending）：等续写轮决定 —— 首个 delta 到达即 `superseded`
 *   （模型完成语优先），续写轮无 delta 或 pending 存活超过 [PENDING_RELEASE_MS]
 *   则 `released`（兜底必读）；
 * - 同一 `dedupeKey` 在同一任务内最多接受一次（第二次 `Skipped(DUP)`）；
 * - 播报关闭（`muted=true`）直接返回 `Skipped(MUTED)`，不进入 pending、不触碰 TTS 播放/焦点；
 * - 只回调脱敏统计事件（actionId/chars/result），不保存句子原文到日志。
 */
class SpeechOutputCoordinator(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val pendingReleaseMs: Long = PENDING_RELEASE_MS
) {

    enum class SkipReason { DUP, MUTED }

    enum class ActionOutcome(val code: String) {
        PLAYED("played"),
        RELEASED("released"),
        SUPERSEDED("superseded"),
        DUP("dup"),
        MUTED("muted")
    }

    sealed class OfferResult {
        data class Accepted(val queuedAsPending: Boolean) : OfferResult()
        data class Skipped(val reason: SkipReason) : OfferResult()
    }

    data class Pending(
        val text: String,
        val dedupeKey: String?,
        val actionId: Long?,
        val enqueuedAtMs: Long
    )

    /** 脱敏动作事件：由调用方写入 `voice.tts action_card` 日志。 */
    data class ActionEvent(
        val actionId: Long?,
        val chars: Int,
        val outcome: ActionOutcome
    )

    var onActionEvent: ((ActionEvent) -> Unit)? = null

    private val acceptedKeys = HashSet<String>()
    private val pending = ArrayDeque<Pending>()

    /**
     * 播报入队：
     * - 动作卡片（`type == TYPE_ACTION_CARD`）默认挂起；[holdPending]=false 时立即记 `played`；
     * - 其他类型（delta/completion）仅检查 muted，不入动作去重；
     * - `dedupeKey` 命中已接受键 → `Skipped(DUP)` 并记 `dup` 事件。
     */
    @Synchronized
    fun offer(
        text: String,
        type: String = TYPE_DELTA,
        dedupeKey: String? = null,
        actionId: Long? = null,
        muted: Boolean = false,
        holdPending: Boolean = true
    ): OfferResult {
        val isActionCard = type == TYPE_ACTION_CARD
        if (isActionCard && muted) {
            notify(ActionEvent(actionId, text.length, ActionOutcome.MUTED))
            return OfferResult.Skipped(SkipReason.MUTED)
        }
        if (!isActionCard) return OfferResult.Accepted(queuedAsPending = false)
        if (dedupeKey != null && dedupeKey in acceptedKeys) {
            notify(ActionEvent(actionId, text.length, ActionOutcome.DUP))
            return OfferResult.Skipped(SkipReason.DUP)
        }
        if (dedupeKey != null) acceptedKeys.add(dedupeKey)
        if (!holdPending || pendingReleaseMs <= 0L) {
            notify(ActionEvent(actionId, text.length, ActionOutcome.PLAYED))
            return OfferResult.Accepted(queuedAsPending = false)
        }
        pending.addLast(Pending(text, dedupeKey, actionId, clock()))
        return OfferResult.Accepted(queuedAsPending = true)
    }

    /** 释放最早挂起的卡片语并记 `released`；无 pending 返回 null。 */
    @Synchronized
    fun releasePending(): Pending? {
        val head = pending.removeFirstOrNull() ?: return null
        notify(ActionEvent(head.actionId, head.text.length, ActionOutcome.RELEASED))
        return head
    }

    /** 按挂起顺序释放全部 pending（续写轮无 delta / 任务收束兜底）。 */
    @Synchronized
    fun releaseAllPending(): List<Pending> {
        if (pending.isEmpty()) return emptyList()
        val out = ArrayList<Pending>(pending.size)
        while (pending.isNotEmpty()) {
            val head = pending.removeFirst()
            notify(ActionEvent(head.actionId, head.text.length, ActionOutcome.RELEASED))
            out.add(head)
        }
        return out
    }

    /** 丢弃最早挂起的卡片语并记 [outcome]（superseded/muted）；无 pending 返回 null。 */
    @Synchronized
    fun dropPending(outcome: ActionOutcome = ActionOutcome.SUPERSEDED): Pending? {
        val head = pending.removeFirstOrNull() ?: return null
        notify(ActionEvent(head.actionId, head.text.length, outcome))
        return head
    }

    /** 丢弃全部挂起卡片语并记 [outcome]（打断 / 关闭播报 / 任务收束）。 */
    @Synchronized
    fun dropAllPending(outcome: ActionOutcome = ActionOutcome.SUPERSEDED) {
        while (pending.isNotEmpty()) {
            val head = pending.removeFirst()
            notify(ActionEvent(head.actionId, head.text.length, outcome))
        }
    }

    /** 续写轮首个 delta 到达：丢弃全部 pending（模型完成语优先，避免同语义叠读）。 */
    @Synchronized
    fun onAssistantDelta(): List<Pending> {
        if (pending.isEmpty()) return emptyList()
        val out = ArrayList<Pending>(pending.size)
        while (pending.isNotEmpty()) {
            val head = pending.removeFirst()
            notify(ActionEvent(head.actionId, head.text.length, ActionOutcome.SUPERSEDED))
            out.add(head)
        }
        return out
    }

    @Synchronized
    fun hasPending(): Boolean = pending.isNotEmpty()

    /** 最早一条 pending 是否已超过 [pendingReleaseMs] 未释放（供定时器与单测判定）。 */
    @Synchronized
    fun hasExpired(nowMs: Long = clock()): Boolean {
        val head = pending.firstOrNull() ?: return false
        return nowMs - head.enqueuedAtMs >= pendingReleaseMs
    }

    /** 新任务开始：丢弃残留 pending 并清空去重键（作用域 = 单次任务会话）。 */
    @Synchronized
    fun reset() {
        dropAllPending(ActionOutcome.SUPERSEDED)
        acceptedKeys.clear()
    }

    private fun notify(event: ActionEvent) {
        onActionEvent?.invoke(event)
    }

    companion object {
        /** 挂起等待模型完成语的最长时间；置 0 时卡片语立即播（design §3.5.2 回退开关）。 */
        const val PENDING_RELEASE_MS = 1500L
        const val TYPE_DELTA = "delta"
        const val TYPE_ACTION_CARD = "action_card"
        const val TYPE_COMPLETION = "completion"
    }
}