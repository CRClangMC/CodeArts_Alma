package com.alma.speech

/** 一次 `finish` 的统计结果：供日志与 R9-T4 的完整性闸门消费（不记录转写原文）。 */
data class AsrFinishReport(
    val text: String,
    val stable: Boolean,
    val decodeLoops: Int,
    val paddingMs: Int,
    val totalMs: Long
)

/**
 * 解码收尾判定（纯逻辑，便于 JVM 单测）：
 * ① 连续两次结果相同且非空 → 稳定，可返回；
 * ② 超过 [timeoutMs] 仍未稳定 → 带着 `stable=false` 返回（由 R9-T4 决定是否提示重说）。
 */
internal object AsrFinishPolicy {

    fun isStable(previous: String, current: String): Boolean =
        current.isNotBlank() && previous == current

    fun isTimedOut(elapsedMs: Long, timeoutMs: Long): Boolean = elapsedMs >= timeoutMs
}