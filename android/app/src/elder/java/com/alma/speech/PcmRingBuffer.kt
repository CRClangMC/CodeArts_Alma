package com.alma.speech

/**
 * 采集期 PCM 环形缓冲（R9-T3）。
 *
 * 引擎尚未就绪（首次加载 ~226MB 模型）时，按下先说出的音频不能丢：
 * 每块 PCM 先入此缓冲，引擎就绪后按原顺序回放。容量 15 秒，**溢出丢最旧、保最新**，
 * 并累计 [droppedBlocks] 供日志告警。仅驻内存、不落盘（隐私要求）。
 *
 * 线程模型：采集线程 `offer`、主线程/预热线程 `drainAll`，所有方法 `@Synchronized`，
 * 保证「回放切换到直通」的瞬间不丢块、不重复块。
 */
internal class PcmRingBuffer(
    private val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES
) {

    private val blocks = ArrayDeque<ShortArray>()
    private var storedSamples = 0

    /** 因容量不足被丢弃的最旧块数（用于 `voice.asr ring` 日志）。 */
    @Volatile
    var droppedBlocks = 0
        private set

    val bufferedSamples: Int
        @Synchronized get() = storedSamples

    val bufferedMs: Int
        @Synchronized get() = storedSamples * 1000 / SAMPLE_RATE

    @Synchronized
    fun offer(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        blocks.addLast(pcm)
        storedSamples += pcm.size
        while (storedSamples > capacitySamples && blocks.size > 1) {
            storedSamples -= blocks.removeFirst().size
            droppedBlocks++
        }
    }

    /** 按入队顺序取出全部数据并清空（回放用）。 */
    @Synchronized
    fun drainAll(): List<ShortArray> {
        val snapshot = blocks.toList()
        clearLocked()
        return snapshot
    }

    @Synchronized
    fun clear() = clearLocked()

    private fun clearLocked() {
        blocks.clear()
        storedSamples = 0
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val DEFAULT_CAPACITY_SAMPLES = SAMPLE_RATE * 15
    }
}