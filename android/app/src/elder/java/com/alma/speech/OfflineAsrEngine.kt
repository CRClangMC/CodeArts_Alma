package com.alma.speech

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import java.io.File
import kotlin.math.sqrt

/**
 * 离线流式语音识别（sherpa-onnx streaming Paraformer）。
 *
 * 模型由 [VoiceModelManager] 下载到 `filesDir/voices/<asr dir>`；
 * 每次按住说话创建一条 [OnlineStream]，边录边喂 16k 单声道 PCM，松手后取最终文本。
 * 全程本地推理，不依赖系统 SpeechRecognizer 与其语音引擎/网络。
 *
 * R9-T3 收尾取舍：
 * - **关闭端点检测**（`enableEndpoint=false`）：按住说话是「一句话连续输入」场景，
 *   端点检测会在句中静音处自行切句，导致后半句落进已结束的端点、尾字被吞。
 * - **补音频而不是补等待**：[TAIL_PADDING_MS] 是真实静音样本，用来把最后半个字的声学上下文
 *   推完；[TAIL_DECODE_TIMEOUT_MS] 是解码稳定判定上限，二者都不是「固定 sleep」的伪修复。
 */
class OfflineAsrEngine(private val modelDir: File) {

    private val lock = Any()
    private var recognizer: OnlineRecognizer? = null

    /** 提前加载模型（首次约 226MB），避免用户按下时才卡住；不申请麦克风、不建流。 */
    fun warmUp() {
        recognizer()
    }

    /** 引擎是否已完成加载（热路径可直通，无需缓冲）。 */
    val isReady: Boolean
        get() = recognizer != null

    fun newStream(): OnlineStream = recognizer().createStream()

    /** 喂一块 16k 单声道 PCM16 并解码已就绪部分。 */
    fun accept(stream: OnlineStream, pcm16: ShortArray) {
        stream.acceptWaveform(pcm16ToFloat(pcm16), SAMPLE_RATE)
        decodeReady(stream)
    }

    private fun decodeReady(stream: OnlineStream) {
        synchronized(lock) {
            val r = recognizer ?: return
            while (r.isReady(stream)) r.decode(stream)
        }
    }

    /**
     * 松手收尾：补尾部静音 → 告知输入结束 → 解码 → 等结果稳定。
     *
     * 稳定判定以 [POLL_INTERVAL_MS] 轮询、最多 [TAIL_DECODE_TIMEOUT_MS]：
     * 连续两次 `getResult().text` 相同即返回 `stable=true`；超时返回 `stable=false`
     * （由 R9-T4 的闸门决定是否提示「再说一遍」，不在此静默丢弃文本）。
     */
    fun finish(
        stream: OnlineStream,
        tailPaddingMs: Int = TAIL_PADDING_MS,
        timeoutMs: Long = TAIL_DECODE_TIMEOUT_MS
    ): AsrFinishReport {
        val startedAt = System.currentTimeMillis()
        synchronized(lock) {
            val r = recognizer
                ?: return AsrFinishReport("", false, 0, tailPaddingMs, 0L)
            if (tailPaddingMs > 0) {
                val silence = FloatArray(SAMPLE_RATE * tailPaddingMs / 1000)
                stream.acceptWaveform(silence, SAMPLE_RATE)
            }
            stream.inputFinished()
            var loops = 0
            var previous = ""
            var current = ""
            while (true) {
                while (r.isReady(stream)) r.decode(stream)
                current = r.getResult(stream).text.trim()
                loops++
                val elapsed = System.currentTimeMillis() - startedAt
                if (AsrFinishPolicy.isStable(previous, current)) {
                    return AsrFinishReport(current, true, loops, tailPaddingMs, elapsed)
                }
                if (AsrFinishPolicy.isTimedOut(elapsed, timeoutMs)) {
                    return AsrFinishReport(current, false, loops, tailPaddingMs, elapsed)
                }
                previous = current
                try {
                    Thread.sleep(POLL_INTERVAL_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return AsrFinishReport(
                        current,
                        false,
                        loops,
                        tailPaddingMs,
                        System.currentTimeMillis() - startedAt
                    )
                }
            }
        }
    }

    private fun recognizer(): OnlineRecognizer = synchronized(lock) {
        recognizer?.let { return it }
        val paraformer = OnlineParaformerModelConfig.builder()
            .setEncoder(File(modelDir, "encoder.int8.onnx").absolutePath)
            .setDecoder(File(modelDir, "decoder.int8.onnx").absolutePath)
            .build()
        val model = OnlineModelConfig.builder()
            .setParaformer(paraformer)
            .setTokens(File(modelDir, "tokens.txt").absolutePath)
            .setNumThreads(2)
            .setDebug(false)
            .build()
        val config = OnlineRecognizerConfig.builder()
            .setFeatureConfig(
                FeatureConfig.builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setFeatureDim(FEATURE_DIM)
                    .build()
            )
            .setOnlineModelConfig(model)
            .setEnableEndpoint(false)
            .setDecodingMethod("greedy_search")
            .build()
        OnlineRecognizer(config).also {
            recognizer = it
            Log.i(TAG, "asr ready: dir=${modelDir.name}")
        }
    }

    fun release() {
        synchronized(lock) {
            recognizer?.release()
            recognizer = null
        }
    }

    companion object {
        private const val TAG = "voice.asr"
        const val SAMPLE_RATE = 16000
        private const val FEATURE_DIM = 80

        /** 松手后补入的尾部静音时长（毫秒）：把最后半个字的声学上下文推完。 */
        const val TAIL_PADDING_MS = 300

        /** 解码稳定判定的最长时间（毫秒）：超时按「未稳定」返回，交由闸门提示重说。 */
        const val TAIL_DECODE_TIMEOUT_MS = 500L

        /** 稳定判定的轮询间隔（毫秒）。 */
        private const val POLL_INTERVAL_MS = 20L

        /** PCM16 → [-1,1] 浮点（纯函数，便于单测）。 */
        fun pcm16ToFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }

        /** 归一化 RMS（0~1），与守常静音阈值同量纲（纯函数，便于单测）。 */
        fun normalizedRms(pcm: ShortArray): Float {
            if (pcm.isEmpty()) return 0f
            var sum = 0.0
            for (s in pcm) {
                val v = s / 32768f
                sum += (v * v).toDouble()
            }
            return sqrt(sum / pcm.size).toFloat()
        }
    }
}