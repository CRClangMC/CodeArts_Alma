package com.alma.speech

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.alma.util.CaptureMode
import com.alma.util.VoicePrefs
import com.k2fsa.sherpa.onnx.OnlineStream
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * 语音识别：按住说话实时识别，松手回填文本（spec 5.9-3、5.6.3）。
 *
 * 全离线：`AudioRecord` 采 16k 单声道 PCM16 喂 [OfflineAsrEngine]（sherpa-onnx 流式 Paraformer）。
 *
 * R9-T3 关键时序（修「首字丢 / 尾字丢」）：
 * 1. **按下第一动作就是开麦**，不等引擎；引擎未就绪期间的 PCM 进 [PcmRingBuffer]，
 *    就绪后按序回放再切直通（`liveMode`），因此冷启动首句不再丢开头。
 * 2. **松手只置排空标志**，采集线程继续 `read` 直到 `read <= 0` 或连续 3 个静音块（≤300ms），
 *    并由采集线程自身 `stop/release`，避免跨线程 `IllegalStateException` 与缓冲残留丢字。
 * 3. 引擎仍未就绪就松手时，不丢弃已采音频：记 `finishWhenReady`，就绪后回放并立即解码。
 *
 * [onRms] 输出**归一化 RMS（0~1）**，与 [com.alma.system.SilenceMonitor] 的静音阈值同量纲。
 * 失败 / 未授权时给出温和提示并引导改打字。`VoicePrefs.captureMode = LEGACY` 可回退旧路径。
 */
class SpeechRecognizerManager(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {},
    private val onEnd: () -> Unit = {},
    private val onRms: (Float) -> Unit = {},
    /** 首次加载/下载语音识别模型时回调一次，界面用于提示「正在准备听话能力」。 */
    private val onPreparing: () -> Unit = {},
    /**
     * 识别收尾的完整统计（R9-T4 闸门消费）；提供时只回调它，不再走 [onResult]/[onError]
     * 的文本分支（保留空回调以兼容旧 `ChatActivity`）。
     */
    private val onFinish: ((AsrFinishReport) -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val attachLock = Any()

    @Volatile private var listening = false
    @Volatile private var preparing = false
    @Volatile private var liveMode = false
    @Volatile private var finishWhenReady = false

    private var engine: OfflineAsrEngine? = null
    private var stream: OnlineStream? = null
    private var ring: PcmRingBuffer? = null
    private var session: AudioCaptureSession? = null

    /** 进入聊天页后台预热：只加载 recognizer，不开麦、不提示（R9-T3.6）。 */
    fun prepareWarm() {
        if (engine != null || preparing) return
        startPrepare(showHint = false)
    }

    fun startListening() {
        if (listening) return
        listening = true
        liveMode = false
        finishWhenReady = false
        val startedAt = System.currentTimeMillis()
        if (VoicePrefs(context).captureMode == CaptureMode.LEGACY) {
            startLegacy(startedAt)
            return
        }
        ring = PcmRingBuffer()
        val captured = beginCapture()
        Log.i(
            TAG,
            "capture_start pressToCaptureMs=${System.currentTimeMillis() - startedAt} " +
                "engineReady=${engine?.isReady == true} mode=BUFFERED"
        )
        if (!captured) return
        val ready = engine
        if (ready != null && ready.isReady) attachStream(ready) else startPrepare(showHint = true)
    }

    /** 松手：排空已采集音频，解码余量并回填文本。 */
    fun stop() {
        if (!listening && !finishWhenReady) return
        listening = false
        val s = stream
        val e = engine
        val capture = session
        capture?.requestStop()
        val released = capture?.awaitCompleted(SESSION_STOP_TIMEOUT_MS) ?: true
        session = null
        if (capture != null) {
            Log.i(
                TAG,
                "release drainBlocks=${capture.drainBlocks} drainMs=${capture.drainMs} " +
                    "tailSilenceBlocks=${capture.tailSilenceBlocks} completed=$released"
            )
        }
        if (s == null || e == null) {
            // 引擎还没就绪：已采音频在环里，等就绪后回放解码，不丢首句
            if ((ring?.bufferedSamples ?: 0) > 0) {
                finishWhenReady = true
                post { onEnd() }
            } else {
                post {
                    onEnd()
                    onError("声音还没准备好，您再按一次或打字告诉我")
                }
            }
            return
        }
        post { onEnd() }
        decodeAndDeliver(s, e)
    }

    /** 取消本次识别（不发结果）。 */
    fun cancel() {
        listening = false
        finishWhenReady = false
        session?.requestStop()
        session = null
        synchronized(attachLock) {
            ring?.clear()
            ring = null
            stream?.let { releaseStreamQuietly(it) }
            stream = null
            liveMode = false
        }
    }

    fun destroy() {
        cancel()
        engine?.release()
        engine = null
    }

    /** 旧路径（A/B 对照）：引擎就绪才开麦，行为与第八轮一致。 */
    private fun startLegacy(startedAt: Long) {
        val ready = engine
        if (ready != null && ready.isReady) {
            val captured = beginCapture()
            Log.i(
                TAG,
                "capture_start pressToCaptureMs=${System.currentTimeMillis() - startedAt} " +
                    "engineReady=true mode=LEGACY"
            )
            if (captured) attachStream(ready)
            return
        }
        if (preparing) return
        startPrepare(showHint = true)
    }

    private fun startPrepare(showHint: Boolean) {
        if (preparing) return
        preparing = true
        if (showHint) onPreparing()
        Thread {
            val result = loadEngine()
            preparing = false
            val eng = result.getOrNull()
            if (eng == null) {
                val reason = result.exceptionOrNull()?.message
                if (showHint) {
                    failWith(
                        when (reason) {
                            REASON_MANIFEST -> "语音识别没有准备好，您先打字告诉我"
                            REASON_DOWNLOAD -> "语音包没下好，网络可能不稳，您先打字告诉我"
                            else -> "语音识别没启动起来，您先打字告诉我"
                        }
                    )
                } else {
                    Log.w(TAG, "warmup failed: $reason")
                }
                return@Thread
            }
            engine = eng
            if (listening) {
                attachStream(eng)
            } else if (finishWhenReady) {
                finishWhenReady = false
                attachStream(eng)
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun loadEngine(): Result<OfflineAsrEngine> = runCatching {
        val voice = VoiceModelManager(context)
        val model = voice.loadManifest().models[VoiceModelManager.MODEL_ASR]
            ?: throw IllegalStateException(REASON_MANIFEST)
        if (!voice.isReady(model)) {
            val ok = runBlocking { voice.ensureModel(model) }
            if (!ok) throw IllegalStateException(REASON_DOWNLOAD)
        }
        OfflineAsrEngine(voice.modelDir(model.dir)).also { it.warmUp() }
    }

    /** 建立采集会话并立即开麦；失败时给出温和提示，返回 false。 */
    private fun beginCapture(): Boolean {
        val rec = createRecorder()
        if (rec == null) {
            failWith("麦克风没打开，您先打字告诉我")
            return false
        }
        val capture = AudioCaptureSession(rec, CHUNK_SAMPLES) { pcm -> onCaptured(pcm) }
        if (!capture.start()) {
            failWith("麦克风没打开，您先打字告诉我")
            return false
        }
        session = capture
        return true
    }

    /** 采集线程回调：直通模式下直接喂引擎，否则入环等待回放。 */
    private fun onCaptured(pcm: ShortArray) {
        onRms(OfflineAsrEngine.normalizedRms(pcm))
        synchronized(attachLock) {
            val e = engine
            val s = stream
            if (liveMode && e != null && s != null) {
                e.accept(s, pcm)
            } else {
                ring?.offer(pcm)
            }
        }
    }

    /** 引擎就绪：建流 → 回放积压 PCM → 切直通。松手早于就绪时直接解码。 */
    private fun attachStream(eng: OfflineAsrEngine) {
        val s = eng.newStream()
        synchronized(attachLock) {
            stream = s
            val buffer = ring
            if (buffer != null) {
                val bufferedMs = buffer.bufferedMs
                val dropped = buffer.droppedBlocks
                val pending = buffer.drainAll()
                if (pending.isNotEmpty()) {
                    Log.i(TAG, "ring replay blocks=${pending.size} bufferedMs=$bufferedMs droppedBlocks=$dropped")
                    pending.forEach { eng.accept(s, it) }
                }
                ring = null
            }
            liveMode = true
        }
        if (listening) post { onReady() } else finishPending(s, eng)
    }

    /** 松手时引擎尚未就绪：就绪后立即结束输入并解码这一句。 */
    private fun finishPending(s: OnlineStream, eng: OfflineAsrEngine) {
        post { onEnd() }
        decodeAndDeliver(s, eng)
    }

    private fun decodeAndDeliver(s: OnlineStream, eng: OfflineAsrEngine) {
        Thread {
            val report = try {
                eng.finish(s)
            } catch (t: Throwable) {
                Log.w(TAG, "asr finish failed: ${t.javaClass.simpleName}")
                null
            } finally {
                releaseStreamQuietly(s)
                synchronized(attachLock) {
                    if (stream === s) stream = null
                    ring?.clear()
                    ring = null
                    liveMode = false
                }
            }
            val text = report?.text.orEmpty()
            Log.i(
                TAG,
                "finish paddingMs=${report?.paddingMs ?: -1} decodeLoops=${report?.decodeLoops ?: 0} " +
                    "stable=${report?.stable ?: false} chars=${text.length} totalMs=${report?.totalMs ?: 0}"
            )
            post {
                val finish = onFinish
                if (report != null && finish != null) {
                    finish(report)
                } else if (text.isBlank()) {
                    onError("没听清，您再试一次或打字告诉我")
                } else {
                    onResult(text)
                }
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun createRecorder(): AudioRecord? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "record permission not granted")
            return null
        }
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return null
        val bufferBytes = max(minBytes * 2, CHUNK_SAMPLES * 2 * 2)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord failed: ${t.javaClass.simpleName}")
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        return rec
    }

    private fun failWith(message: String) {
        listening = false
        finishWhenReady = false
        post {
            onEnd()
            onError(message)
        }
    }

    private fun releaseStreamQuietly(s: OnlineStream) {
        try {
            s.release()
        } catch (t: Throwable) {
            Log.w(TAG, "stream release: ${t.javaClass.simpleName}")
        }
    }

    private fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val TAG = "voice.asr"
        private const val CHUNK_SAMPLES = 1600
        private const val SAMPLE_RATE = OfflineAsrEngine.SAMPLE_RATE
        private const val SESSION_STOP_TIMEOUT_MS = 800L
        private const val REASON_MANIFEST = "manifest"
        private const val REASON_DOWNLOAD = "download"
    }
}

/**
 * 单次采集会话（R9-T3）：`AudioRecord` 的 `start/read/stop/release` 全部在**同一线程**完成。
 *
 * 松手只置 [requestStop]（幂等），采集线程继续 `read` 直到 `read <= 0` 或连续 3 个静音块
 * （`DRAIN_MAX_BLOCKS × 100ms`），确保 `AudioRecord` 内部缓冲里的尾部音频被取出再释放。
 */
private class AudioCaptureSession(
    private val recorder: AudioRecord,
    private val chunkSamples: Int,
    private val onBlock: (ShortArray) -> Unit
) {
    private val done = CountDownLatch(1)
    private val thread = Thread({ run() }, "alma-audio-capture").apply {
        isDaemon = true
        priority = Thread.MAX_PRIORITY
    }

    @Volatile private var drainRequested = false
    private var stopRequestedAt = 0L

    var drainBlocks = 0
        private set
    var drainMs = 0L
        private set
    var tailSilenceBlocks = 0
        private set

    fun start(): Boolean = try {
        recorder.startRecording()
        thread.start()
        true
    } catch (t: Throwable) {
        Log.w(TAG, "startRecording failed: ${t.javaClass.simpleName}")
        try {
            recorder.release()
        } catch (_: Throwable) {
            // 初始化失败的 recorder 可能已不可用，释放失败无需再处理
        }
        false
    }

    fun requestStop() {
        if (stopRequestedAt == 0L) stopRequestedAt = System.currentTimeMillis()
        drainRequested = true
    }

    fun awaitCompleted(timeoutMs: Long): Boolean = try {
        done.await(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private fun run() {
        val buffer = ShortArray(chunkSamples)
        try {
            while (true) {
                val n = try {
                    recorder.read(buffer, 0, buffer.size)
                } catch (t: Throwable) {
                    Log.w(TAG, "read failed: ${t.javaClass.simpleName}")
                    break
                }
                if (n <= 0) {
                    if (drainRequested) break
                    continue
                }
                val pcm = buffer.copyOf(n)
                onBlock(pcm)
                if (drainRequested) {
                    drainBlocks++
                    if (OfflineAsrEngine.normalizedRms(pcm) < SILENCE_RMS) {
                        tailSilenceBlocks++
                    } else {
                        tailSilenceBlocks = 0
                    }
                    if (tailSilenceBlocks >= DRAIN_SILENCE_BLOCKS || drainBlocks >= DRAIN_MAX_BLOCKS) break
                }
            }
        } finally {
            if (stopRequestedAt > 0) drainMs = System.currentTimeMillis() - stopRequestedAt
            try {
                recorder.stop()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "recorder stop: ${e.javaClass.simpleName}")
            } catch (_: Throwable) {
                // stop 的其它异常同样不影响后续 release
            }
            try {
                recorder.release()
            } catch (t: Throwable) {
                Log.w(TAG, "recorder release: ${t.javaClass.simpleName}")
            }
            done.countDown()
        }
    }

    companion object {
        private const val TAG = "voice.asr"
        private const val SILENCE_RMS = 0.01f
        private const val DRAIN_SILENCE_BLOCKS = 3
        private const val DRAIN_MAX_BLOCKS = 3
    }
}