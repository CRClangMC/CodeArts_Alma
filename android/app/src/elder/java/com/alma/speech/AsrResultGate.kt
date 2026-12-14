package com.alma.speech

/** 完整性闸门判定结果（R9-T4）。 */
sealed class GateResult {

    /** 统计量满足完整性：按原路径处理（是否自动发送由调用方结合偏好决定）。 */
    data class Complete(val text: String) : GateResult()

    /** 判定为不完整：保留文本供回填，不自动发送。 */
    data class Incomplete(val text: String, val reason: Reason) : GateResult()

    /** 不完整原因（仅统计量判定，不做关键词猜测）。 */
    enum class Reason(val code: String) {
        /** 最终文本为空，但采集期存在有效能量块（≥[AsrResultGate.MIN_ENERGY_BLOCKS]）。 */
        EMPTY("empty"),

        /** 有效语音时长与字数比值低于阈值（默认 <1.2 字/秒）。 */
        SHORT("short"),

        /** 命中解码超时阈值且结果仍未稳定（`stable=false`）。 */
        UNSTABLE("unstable")
    }
}

/**
 * 识别完整性闸门（spec 7.2.2-5、design §3.1.3(5)）：**只消费统计量**，不做关键词猜测。
 *
 * - `empty`：文本为空但采集期有效能量块 ≥5（100ms/块，即有效语音 ≥500ms）；
 * - `short`：字数 / 有效语音秒数 < [MIN_CHARS_PER_SECOND]（默认 1.2 字/秒）；
 * - `unstable`：解码收尾命中超时（`totalMs >= timeoutMs`）且 `stable=false`。
 *
 * 命中任一条件返回 [GateResult.Incomplete] 并保留文本供输入框回填；否则 [GateResult.Complete]。
 */
object AsrResultGate {

    /** 采集块时长：`CHUNK_SAMPLES=1600 @16k` = 100ms。 */
    const val BLOCK_MS = 100

    /** 空文本判定为「有说话但没识别出来」所需的最少有效能量块数。 */
    const val MIN_ENERGY_BLOCKS = 5

    /** 明显偏短的阈值（字/秒），低于该值视为不完整。 */
    const val MIN_CHARS_PER_SECOND = 1.2

    /**
     * 评估一次识别收尾是否完整。
     *
     * @param report 解码收尾统计（`text`/`stable`/`totalMs` 等）
     * @param speechMs 有效语音时长（有效能量块数 × [BLOCK_MS]）
     */
    fun evaluate(
        report: AsrFinishReport,
        speechMs: Int,
        minCharsPerSecond: Double = MIN_CHARS_PER_SECOND,
        minEnergyBlocks: Int = MIN_ENERGY_BLOCKS,
        timeoutMs: Long = OfflineAsrEngine.TAIL_DECODE_TIMEOUT_MS
    ): GateResult {
        val text = report.text.trim()
        val energyBlocks = if (speechMs > 0) speechMs / BLOCK_MS else 0
        if (text.isEmpty()) {
            return if (energyBlocks >= minEnergyBlocks) {
                GateResult.Incomplete(text, GateResult.Reason.EMPTY)
            } else {
                GateResult.Complete(text)
            }
        }
        val seconds = speechMs / 1000.0
        if (seconds > 0.0 && text.length / seconds < minCharsPerSecond) {
            return GateResult.Incomplete(text, GateResult.Reason.SHORT)
        }
        if (timeoutMs > 0L && !report.stable && report.totalMs >= timeoutMs) {
            return GateResult.Incomplete(text, GateResult.Reason.UNSTABLE)
        }
        return GateResult.Complete(text)
    }
}