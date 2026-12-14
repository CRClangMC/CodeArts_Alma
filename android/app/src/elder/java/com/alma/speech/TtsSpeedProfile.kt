package com.alma.speech

/**
 * 播报语速档位（R9-05 / design §3.1.6-2）：合成侧语速参数（不是播放倍速）。
 *
 * - 默认 1.70（相对基线 1.50 提升约 13%），三档 1.50（回退基线）/1.70（默认）/1.85（更快）；
 * - 合法区间 1.30~1.90，越界（含 NaN/无穷）一律回落 1.70；
 * - [current] 为当前生效值，播放线程每句合成前读取；
 * - 连续 ≥3 句 `rtf > 1.0` 时本次会话自动降档到 1.50（只影响当前播放，不写回偏好）。
 *
 * 纯 Kotlin 实现，便于 JVM 单测。
 */
object TtsSpeedProfile {

    const val SPEED_SLOW = 1.50f
    const val SPEED_DEFAULT = 1.70f
    const val SPEED_FAST = 1.85f
    const val MIN_SPEED = 1.30f
    const val MAX_SPEED = 1.90f

    /** 合成耗时 / 音频时长 超过该值视为「合成跟不上播放」。 */
    const val RTF_DOWNGRADE_THRESHOLD = 1.0
    const val RTF_DOWNGRADE_STREAK = 3

    /** 三档预设（顺序即界面展示顺序：慢 / 中 / 快）。 */
    val presets: List<Float> = listOf(SPEED_SLOW, SPEED_DEFAULT, SPEED_FAST)

    @Volatile
    var current: Float = SPEED_DEFAULT
        private set

    private var consecutiveHighRtf = 0
    private var sessionDowngraded = false

    @Synchronized
    fun normalize(speed: Float): Float =
        if (speed.isFinite() && speed >= MIN_SPEED && speed <= MAX_SPEED) speed else SPEED_DEFAULT

    /** 应用用户档位（持久化值）：归一后生效，并重置本次会话的降档计数。 */
    @Synchronized
    fun apply(speed: Float): Float {
        consecutiveHighRtf = 0
        sessionDowngraded = false
        current = normalize(speed)
        return current
    }

    /**
     * 记录一句合成的 rtf（costMs / audioMs）。
     * 连续 ≥3 句 `rtf > 1.0` 时首次返回 true（调用方记 warn），并把 [current] 降档为 1.50。
     */
    @Synchronized
    fun onSynthRtf(rtf: Double): Boolean {
        if (sessionDowngraded) return false
        if (rtf.isFinite() && rtf > RTF_DOWNGRADE_THRESHOLD) {
            consecutiveHighRtf += 1
        } else {
            consecutiveHighRtf = 0
        }
        if (consecutiveHighRtf >= RTF_DOWNGRADE_STREAK) {
            sessionDowngraded = true
            current = SPEED_SLOW
            return true
        }
        return false
    }

    /** 只清会话降档计数，不改变当前档位（供单测/会话重置使用）。 */
    @Synchronized
    fun resetSession() {
        consecutiveHighRtf = 0
        sessionDowngraded = false
    }
}