package com.alma.speech

import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsCallback
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * 离线神经 TTS（sherpa-onnx + VITS `vits-zh-ll`）。
 *
 * 模型目录由 [VoiceModelManager] 下载到 `filesDir/voices/tts-vits-zh-ll`。
 * 合成返回 16-bit 单声道 PCM，交给 [StreamingTtsManager] 用 AudioTrack 播放；
 * 全程本地推理，不依赖系统 TextToSpeech 及其在线语音包。
 */
class OfflineTtsEngine(private val modelDir: File) {

    private var tts: OfflineTts? = null

    fun sampleRate(): Int = engine().sampleRate

    fun synthesize(text: String, speakerId: Int = 0, speed: Float = 1.0f): ShortArray {
        val audio = engine().generate(text, speakerId, speed)
        return floatToPcm16(audio.samples)
    }

    /**
     * 流式合成：边生成边把 PCM 交给 [sink] 写入播放器，句与句之间不用等整段合成完。
     * [sink] 返回 false 表示调用方已打断，合成立即停止。
     * @return 是否完整合成（false 表示被中途叫停）
     */
    fun synthesizeStream(
        text: String,
        speakerId: Int = 0,
        speed: Float = 1.0f,
        sink: (ShortArray) -> Boolean,
    ): Boolean {
        var continueGenerating = true
        engine().generateWithCallback(text, speakerId, speed, OfflineTtsCallback { samples ->
            continueGenerating = sink(floatToPcm16(samples))
            if (continueGenerating) 1 else 0
        })
        return continueGenerating
    }

    @Synchronized
    private fun engine(): OfflineTts {
        tts?.let { return it }
        val vits = OfflineTtsVitsModelConfig.builder()
            .setModel(modelFile().absolutePath)
            .setTokens(File(modelDir, "tokens.txt").absolutePath)
            .setLexicon(File(modelDir, "lexicon.txt").absolutePath)
            .setDictDir(File(modelDir, "dict").absolutePath)
            .build()
        val model = OfflineTtsModelConfig.builder()
            .setVits(vits)
            .setNumThreads(2)
            .setDebug(false)
            .build()
        val config = OfflineTtsConfig.builder()
            .setModel(model)
            .setMaxNumSentences(1)
            // 每段音频尾部默认按 20% 时长补静音，逐句合成时会放大成「一顿一顿」。
            // 取值必须落在 sherpa-onnx 的 [0.01, 10.00] 区间内，0f 会让配置校验失败、引擎直接抛异常。
            .setSilenceScale(0.01f)
            // 文本正则化：让「8点」「15℃」「138xxxx」按中文读法念出来，而不是逐字符
            .setRuleFsts(ruleFsts())
            .build()
        return OfflineTts(config).also {
            tts = it
            Log.i(TAG, "tts ready: sampleRate=${it.sampleRate}, speakers=${it.numSpeakers}")
        }
    }

    fun release() {
        tts?.release()
        tts = null
    }

    /** 兼容两代模型命名：优先 `model.onnx`，否则取目录内唯一的 `*.onnx`。 */
    private fun modelFile(): File {
        val preferred = File(modelDir, "model.onnx")
        if (preferred.isFile) return preferred
        return modelDir.listFiles { f -> f.isFile && f.extension == "onnx" }
            ?.singleOrNull() ?: preferred
    }

    /** 只拼存在的 FST，缺文件时宁可不做正则化，也不能让引擎初始化失败。 */
    private fun ruleFsts(): String =
        RULE_FSTS.map { File(modelDir, it) }
            .filter { it.isFile }
            .joinToString(",") { it.absolutePath }

    private fun floatToPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            out[i] = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        return out
    }

    companion object {
        private const val TAG = "voice.tts"
        private val RULE_FSTS = listOf(
            "phone.fst",
            "date.fst",
            "number.fst",
            "new_heteronym.fst",
        )
    }
}