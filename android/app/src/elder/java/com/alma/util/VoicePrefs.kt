package com.alma.util

import android.content.Context
import com.alma.speech.TtsSpeedProfile

/** 语音采集模式：`BUFFERED` 按下即开麦（新路径）；`LEGACY` 引擎就绪才开麦（真机 A/B 对照用）。 */
enum class CaptureMode { BUFFERED, LEGACY }

/** 语音播报偏好（大喇叭开关）：关闭后仍展示文字，只是不出声。 */
class VoicePrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var speakEnabled: Boolean
        get() = prefs.getBoolean(KEY_SPEAK_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SPEAK_ENABLED, value).apply()
        }

    /**
     * 识别完整时的处置（R9-T4 回退开关）：默认 `true` —— 完整即自动发送，不多按一次；
     * 置 `false` 时识别结果一律回填输入框待确认（逐句校对场景）。
     */
    var autoSendWhenComplete: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SEND, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SEND, value).apply()
        }

    /**
     * 采集模式（R9-T3 回退开关）：默认 `BUFFERED`。
     * 置 `LEGACY` 可回到「引擎就绪才开麦」的旧行为，用于复现/对照首字丢失问题。
     */
    var captureMode: CaptureMode
        get() {
            val raw = prefs.getString(KEY_CAPTURE_MODE, CaptureMode.BUFFERED.name)
            return CaptureMode.entries.firstOrNull { it.name == raw } ?: CaptureMode.BUFFERED
        }
        set(value) {
            prefs.edit().putString(KEY_CAPTURE_MODE, value.name).apply()
        }

    /**
     * 任务推进的工具轮次上限（R9-T5 回退开关）：默认 3；
     * 置 1 可恢复第八轮「只推进一轮工具」的行为（越界回落 3）。
     */
    var toolMaxRounds: Int
        get() = prefs.getInt(KEY_TOOL_MAX_ROUNDS, 3).let { if (it in 1..3) it else 3 }
        set(value) {
            prefs.edit().putInt(KEY_TOOL_MAX_ROUNDS, value.coerceIn(1, 3)).apply()
        }

    /**
     * 工具执行后是否自动续写（R9-T5 回退开关）：默认 true；
     * 置 false 时首轮工具执行后不再续写，直接播报卡片结论（最小可用）。
     */
    var toolAutoAdvance: Boolean
        get() = prefs.getBoolean(KEY_TOOL_AUTO_ADVANCE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TOOL_AUTO_ADVANCE, value).apply()
        }

    /**
     * 播报语速档位（R9-05，合成侧倍率）：默认 1.70；合法区间 1.30~1.90，越界回落 1.70；
     * 三档 1.50（回退基线）/ 1.70（默认）/ 1.85（更快）持久化，重启保持，回退无需重编。
     */
    var speechSpeed: Float
        get() = TtsSpeedProfile.normalize(
            prefs.getFloat(KEY_SPEECH_SPEED, TtsSpeedProfile.SPEED_DEFAULT)
        )
        set(value) {
            prefs.edit().putFloat(KEY_SPEECH_SPEED, TtsSpeedProfile.normalize(value)).apply()
        }

    companion object {
        private const val PREFS_NAME = "alma_voice"
        private const val KEY_SPEAK_ENABLED = "speak_enabled"
        private const val KEY_CAPTURE_MODE = "capture_mode"
        private const val KEY_AUTO_SEND = "auto_send_when_complete"
        private const val KEY_TOOL_MAX_ROUNDS = "tool_max_rounds"
        private const val KEY_TOOL_AUTO_ADVANCE = "tool_auto_advance"
        private const val KEY_SPEECH_SPEED = "speech_speed"
    }
}