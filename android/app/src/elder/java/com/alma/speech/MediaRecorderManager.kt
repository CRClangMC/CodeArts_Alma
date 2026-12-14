package com.alma.speech

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import kotlin.math.min

/**
 * 原生录音 + 振幅（RMS）采样。
 *
 * 说明：按住说话由 [SpeechRecognizerManager] 独占麦克风做实时识别；本类作为**独立**录音能力，
 * 主要供守常后台「长静音检测」（S13）使用，避免与识别并行抢麦导致识别失败。
 * 每次采样 100ms，归一化到 0f~1f，供长静音阈值（RMS<500/32767）判定。
 */
class MediaRecorderManager(private val context: Context) {

    /** 一次录音结果。 */
    data class RecorderResult(
        val durationMs: Long,
        val rmsSamples: List<Float>,
        /** 时长 <300ms 视为误触。 */
        val tooShort: Boolean
    )

    @Volatile
    private var sampling = false
    private var sampler: Thread? = null
    private var recorder: MediaRecorder? = null
    private var startMs = 0L
    private var outputFile: File? = null
    private val samples = ArrayList<Float>()

    /** 开始录音；权限缺失/设备异常返回 false（调用方负责引导授权）。 */
    fun start(): Boolean {
        release()
        return try {
            val file = File.createTempFile("alma_rec_", ".m4a", context.cacheDir)
            outputFile = file
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16_000)
            r.setAudioChannels(1)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            startMs = System.currentTimeMillis()
            samples.clear()
            startSampling(r)
            true
        } catch (e: Exception) {
            // 根因记录在调用侧日志，这里释放资源不掩盖异常类型
            release()
            false
        }
    }

    /** 停止录音，返回时长与 RMS 采样；<300ms 标为误触。 */
    fun stop(): RecorderResult {
        val duration = if (startMs > 0L) System.currentTimeMillis() - startMs else 0L
        sampling = false
        sampler?.join(300)
        sampler = null
        try {
            recorder?.stop()
        } catch (_: RuntimeException) {
            // 录音过短时 stop 可能抛 IllegalArgumentException，按误触处理
        }
        val rms = ArrayList(samples)
        release()
        return RecorderResult(durationMs = duration, rmsSamples = rms, tooShort = duration < 300L)
    }

    fun release() {
        sampling = false
        sampler = null
        try {
            recorder?.release()
        } catch (_: Exception) {
            // release 幂等，忽略
        }
        recorder = null
        startMs = 0L
        outputFile?.delete()
        outputFile = null
    }

    private fun startSampling(r: MediaRecorder) {
        sampling = true
        sampler = Thread {
            while (sampling) {
                val amp = try {
                    r.maxAmplitude
                } catch (_: Exception) {
                    0
                }
                samples.add(min(amp / 32767f, 1f))
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.also { it.isDaemon = true; it.start() }
    }
}