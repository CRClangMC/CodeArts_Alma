package com.alma.system

/**
 * 守常三触发的判定规则与阈值（spec 5.13-2/3/4/5/6/8）。
 *
 * 阈值来源：
 * - 危急关键词：**分句精确匹配** `{摔倒, 救命, 救救我, 摔倒了}`。使用包含式匹配会把
 *   「我没摔倒」「不用救命」等否定句误判为紧急，故按标点切分后要求整句命中。
 * - 长静音：归一化 RMS `<500/32767≈0.0153` 持续 `≥10s` 且未松手。第八轮 ASR 离线化后，
 *   按住说话与独立录音（MediaRecorderManager）都由 PCM 计算归一化 RMS，阈值统一为
 *   `SILENCE_RMS_THRESHOLD`；`SILENCE_DB_THRESHOLD` 仅为系统 SpeechRecognizer 时期历史常量。
 * - 心跳：`24h` 无交互视为超时；服务内每 `1h` 上报一次（spec 要求间隔 ≤1h）。
 * - 冷却：同类触发本地 `30min` 内不重复告警，后端另有 Redis 冷却键兜底。
 */
object GuardTriggerEvaluator {

    val CRITICAL_KEYWORDS = setOf("摔倒", "救命", "救救我", "摔倒了")

    const val SILENCE_SECONDS = 10
    const val SILENCE_RMS_THRESHOLD = 500f / 32767f
    const val SILENCE_DB_THRESHOLD = 0f
    const val HEARTBEAT_ALERT_HOURS = 24.0
    const val HEARTBEAT_INTERVAL_MS = 60L * 60L * 1000L
    const val COOLDOWN_MILLIS = 30L * 60L * 1000L

    private val SPLITTERS = charArrayOf(
        '，', '。', '！', '？', '；', '、', ',', '.', '!', '?', ';', '\n', '\r', '\t', ' '
    )

    /** 命中返回关键词本身，否则 null。 */
    fun matchKeyword(text: String): String? {
        if (text.isBlank()) return null
        val parts = text.split(*SPLITTERS).map { it.trim() }.filter { it.isNotEmpty() }
        return parts.firstOrNull { it in CRITICAL_KEYWORDS }
    }

    /** MediaRecorder 路径：末段 ≥seconds 的采样是否全部低于 RMS 阈值（100ms/采样）。 */
    fun isSilenceWindow(samples: List<Float>, seconds: Int = SILENCE_SECONDS): Boolean {
        val need = seconds * 10
        if (samples.size < need) return false
        return samples.takeLast(need).all { it < SILENCE_RMS_THRESHOLD }
    }

    fun isHeartbeatTimeout(
        lastInteractionAt: Long,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (lastInteractionAt <= 0L) return false
        return now - lastInteractionAt > (HEARTBEAT_ALERT_HOURS * 3_600_000L).toLong()
    }
}

/**
 * 按住说话期间的长静音监测（spec 5.13-6）：连续静音 ≥10s 且未松手 → 回调一次。
 * 用户松手或出现人声时 [reset] 立即恢复，不再告警。
 */
class SilenceMonitor(
    private val onAbnormal: () -> Unit,
    private val threshold: Float = GuardTriggerEvaluator.SILENCE_RMS_THRESHOLD,
    private val seconds: Int = GuardTriggerEvaluator.SILENCE_SECONDS
) {
    private var silentSince = 0L
    private var fired = false

    fun onRms(rms: Float, now: Long = System.currentTimeMillis()) {
        if (rms > threshold) {
            reset()
            return
        }
        if (silentSince == 0L) silentSince = now
        if (!fired && now - silentSince >= seconds * 1_000L) {
            fired = true
            onAbnormal()
        }
    }

    fun reset() {
        silentSince = 0L
        fired = false
    }
}