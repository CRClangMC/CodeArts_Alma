package com.alma.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

/**
 * 流式按句播报（spec 5.9-5/7），全离线合成。
 *
 * 根因：此前用系统 [android.speech.tts.TextToSpeech]，依赖设备语音引擎与语音包，
 * 部分机型/无网络时不可用。现改为 [OfflineTtsEngine] 本地推理：
 * - 首次出声前后台确保模型就绪（[VoiceModelManager] 下载 + SHA256 校验），失败回调 [onUnavailable]；
 * - 一条 `MODE_STREAM` 的 [AudioTrack] 连续写入：边合成边播，句子之间不重建播放器、不等整段合成；
 * - 仍保留音频焦点申请/释放、打断清队、切句入队、muted 静音等既有行为。
 */
class StreamingTtsManager(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceSeq = AtomicInteger(0)
    private val queue = ArrayDeque<Utterance>()
    private val queueLock = java.lang.Object()
    private val buffer = StringBuilder()
    private var bufferType = TYPE_DELTA

    /** 队列元素带类型：delta（流式回复）/ action_card（动作卡片）/ completion（完成语）。 */
    private data class Utterance(val text: String, val type: String)

    private var ttsEngine: OfflineTtsEngine? = null
    @Volatile private var playerTrack: AudioTrack? = null
    @Volatile private var ready = false
    @Volatile private var preparing = false
    @Volatile private var playing = false
    @Volatile private var sampleRate = DEFAULT_SAMPLE_RATE
    private var focusRequest: AudioFocusRequest? = null

    /** 首次下载模型时回调一次（界面提示「正在准备声音」）。 */
    var onPreparing: (() -> Unit)? = null

    /** 模型下载校验完成、引擎可发声时回调一次。 */
    var onReady: (() -> Unit)? = null

    /** 引擎/模型不可用时回调（仅一次），调用方据此提示「先看文字吧」。 */
    var onUnavailable: (() -> Unit)? = null

    /** 大喇叭开关：关闭后不播报、不申请音频焦点，只丢弃流式增量。 */
    var muted: Boolean = false
        set(value) {
            field = value
            if (value) {
                stopInternal()
            } else {
                prepareEngine()
            }
        }

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        // 被电话/其它音频抢占时立即停播，避免继续「对着空气说话」
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            mainHandler.post { stopInternal() }
        }
    }

    /** 由界面在明确要出声时调用（大喇叭开着才下载 135MB 模型，静音用户不浪费流量）。 */
    fun prepare() {
        prepareEngine()
    }

    private fun prepareEngine() {
        if (ready || preparing || muted) return
        preparing = true
        Thread {
            try {
                val voice = VoiceModelManager(appContext)
                val model = runCatching { voice.loadManifest() }.getOrNull()
                    ?.models?.get(VoiceModelManager.MODEL_TTS)
                if (model == null) {
                    Log.w(TAG, "tts manifest missing")
                    mainHandler.post { onUnavailable?.invoke() }
                    return@Thread
                }
                val dir = voice.modelDir(model.dir)
                if (!voice.isReady(model)) {
                    mainHandler.post { onPreparing?.invoke() }
                    val ok = runBlocking { voice.ensureModel(model) }
                    if (!ok) {
                        Log.w(TAG, "tts model download failed")
                        mainHandler.post { onUnavailable?.invoke() }
                        return@Thread
                    }
                }
                val engine = OfflineTtsEngine(dir)
                try {
                    sampleRate = engine.sampleRate()
                } catch (e: Throwable) {
                    Log.w(TAG, "tts engine init failed: ${e.javaClass.simpleName}")
                    mainHandler.post { onUnavailable?.invoke() }
                    return@Thread
                }
                ttsEngine = engine
                ready = true
                mainHandler.post {
                    onReady?.invoke()
                    startPlayback()
                }
            } finally {
                preparing = false
            }
        }.start()
    }

    /** 喂入文本，遇到句末标点即切句入队；[type] 区分 delta / action_card / completion。 */
    fun feed(delta: String, type: String = TYPE_DELTA) {
        if (muted || delta.isEmpty()) return
        // 类型切换时先把旧缓冲按旧类型入队，避免动作卡片被当成流式回复（或反之）
        if (buffer.isNotEmpty() && bufferType != type) {
            val rest = buffer.toString().trim()
            buffer.setLength(0)
            if (rest.isNotEmpty()) enqueue(rest, bufferType)
        }
        bufferType = type
        buffer.append(delta)
        extractSentences()
        startPlayback()
    }

    /** 流结束时把缓冲剩余文本入队。 */
    fun finish() {
        if (muted) {
            buffer.setLength(0)
            synchronized(queueLock) { queue.clear() }
            return
        }
        val rest = buffer.toString().trim()
        buffer.setLength(0)
        if (rest.isNotEmpty()) {
            enqueue(rest, bufferType)
        } else {
            wakePlayer()
        }
        startPlayback()
    }

    /** 打断：清空队列与缓冲、停播并释放音频焦点（防叠音）。 */
    fun stop() {
        stopInternal()
    }

    private fun stopInternal() {
        // 递增序号让在途合成立即失效，避免打断后旧句又冒出来
        utteranceSeq.incrementAndGet()
        synchronized(queueLock) {
            queue.clear()
            buffer.setLength(0)
            queueLock.notifyAll()
        }
        playing = false
        releaseTrack(playerTrack)
        playerTrack = null
        abandonFocus()
    }

    fun shutdown() {
        stopInternal()
        ttsEngine?.release()
        ttsEngine = null
        ready = false
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun extractSentences() {
        while (true) {
            val idx = splitIndex()
            if (idx < 0) break
            val sentence = buffer.substring(0, idx + 1).trim()
            buffer.delete(0, idx + 1)
            if (sentence.isNotEmpty()) enqueue(sentence, bufferType)
        }
    }

    /**
     * 优先在硬标点处断句；只有整句已经很长时才退回逗号。
     * 早期版本把逗号当句末，一句话被切成若干碎片，每片重新建一次 AudioTrack，听感「一顿一顿」。
     */
    private fun splitIndex(): Int = findSplitIndex(buffer)

    private fun enqueue(sentence: String, type: String) {
        if (sentence.isBlank()) return
        synchronized(queueLock) {
            queue.addLast(Utterance(sentence, type))
            queueLock.notifyAll()
        }
    }

    private fun wakePlayer() {
        synchronized(queueLock) { queueLock.notifyAll() }
    }

    private fun hasQueued(): Boolean = synchronized(queueLock) { queue.isNotEmpty() }

    /**
     * 取下一条句子。流式文本可能短暂断档（模型还在吐字），这里等一小会儿再收摊，
     * 免得一段回复被打断成多次 AudioTrack 重建。
     */
    private fun takeNext(): Utterance? = synchronized(queueLock) {
        if (queue.isEmpty()) {
            queueLock.wait(IDLE_WAIT_MS)
        }
        queue.removeFirstOrNull()
    }

    private fun startPlayback() {
        if (!ready || playing) return
        val engine = ttsEngine ?: return
        if (!hasQueued()) return
        if (!requestFocus()) {
            // 焦点拿不到（如正在通话）：句子留在队列里，等下一次 feed/finish 再试，不假装播报
            return
        }
        playing = true
        val seq = utteranceSeq.incrementAndGet()
        Thread { playLoop(engine, seq) }.start()
    }

    private fun playLoop(engine: OfflineTtsEngine, seq: Int) {
        val rate = sampleRate
        var track: AudioTrack? = null
        var writtenFrames = 0L
        try {
            track = createStreamTrack(rate)
            playerTrack = track
            track.play()
            while (seq == utteranceSeq.get()) {
                val utterance = takeNext() ?: break
                val sentence = utterance.text
                val speed = TtsSpeedProfile.current
                var synthSamples = 0
                val startedAt = SystemClock.elapsedRealtime()
                engine.synthesizeStream(sentence, SPEAKER_ID, speed) { pcm ->
                    val current = track
                    if (seq != utteranceSeq.get() || current == null) {
                        return@synthesizeStream false
                    }
                    if (pcm.isEmpty()) return@synthesizeStream true
                    val written = current.write(pcm, 0, pcm.size)
                    if (written <= 0) return@synthesizeStream false
                    writtenFrames += written
                    synthSamples += pcm.size
                    true
                }
                val rtf = logSynth(
                    sentence,
                    synthSamples,
                    SystemClock.elapsedRealtime() - startedAt,
                    speed,
                    utterance.type
                )
                if (TtsSpeedProfile.onSynthRtf(rtf)) {
                    Log.w(TAG, "downgrade speed=%.2f reason=rtf".format(TtsSpeedProfile.SPEED_SLOW))
                }
            }
            val current = track
            if (current != null && seq == utteranceSeq.get()) {
                awaitDrain(current, writtenFrames)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "tts playback failed: ${e.javaClass.simpleName}")
        } finally {
            playerTrack = null
            releaseTrack(track)
            playing = false
            if (seq == utteranceSeq.get()) {
                if (hasQueued()) mainHandler.post { startPlayback() } else abandonFocus()
            }
        }
    }

    /** 客观量化语速：字数 / 音频时长（字/秒）+ 合成耗时 + 实际使用的合成语速。 */
    private fun logSynth(
        sentence: String,
        samples: Int,
        costMs: Long,
        speed: Float,
        type: String
    ): Double {
        val audioMs = samples * 1000L / sampleRate.coerceAtLeast(1)
        val charsPerSec = if (audioMs > 0) sentence.length * 1000.0 / audioMs else 0.0
        val rtf = costMs.toDouble() / audioMs.coerceAtLeast(1)
        Log.i(
            TAG,
            "synth: type=$type chars=${sentence.length} audioMs=$audioMs costMs=$costMs " +
                "speed=%.2f charsPerSec=%.2f rtf=%.2f".format(speed, charsPerSec, rtf)
        )
        return rtf
    }

    private fun createStreamTrack(rate: Int): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = if (minBuffer > 0) minBuffer * 2 else rate / 2
        return AudioTrack.Builder()
            .setAudioAttributes(audioAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** 等缓冲区里的声音播完再释放，否则最后几个字会被截掉。 */
    private fun awaitDrain(track: AudioTrack, writtenFrames: Long) {
        val deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (track.playbackHeadPosition.toLong() >= writtenFrames) return
            Thread.sleep(20L)
        }
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            track.stop()
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
    }

    private fun requestFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focusRequest ?: AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
                .setAudioAttributes(audioAttributes)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    companion object {
        private const val TAG = "voice.tts"
        private const val DEFAULT_SAMPLE_RATE = 16000
        // vits-zh-ll 是 5 说话人 16k 模型；0 号偏甜，改这里可换音色（0..4）
        internal const val SPEAKER_ID = 0
        // 适老化：fanchen-C 实测 0.85/0.95/1.05/1.30/1.45/1.50 均偏慢；R9-05 定稿 1.70，回退基线 1.50
        internal const val DEFAULT_SPEECH_SPEED = TtsSpeedProfile.SPEED_DEFAULT
        internal const val ROLLBACK_SPEECH_SPEED = TtsSpeedProfile.SPEED_SLOW
        internal const val TYPE_DELTA = SpeechOutputCoordinator.TYPE_DELTA
        internal const val TYPE_ACTION_CARD = SpeechOutputCoordinator.TYPE_ACTION_CARD
        internal const val TYPE_COMPLETION = SpeechOutputCoordinator.TYPE_COMPLETION
        private const val IDLE_WAIT_MS = 1000L
        private const val DRAIN_TIMEOUT_MS = 4000L
        internal const val LONG_SENTENCE_CHARS = 18
        internal val HARD_DELIMITERS = charArrayOf('。', '！', '？', '；', '…', '\n', '.', '!', '?', ';')
        internal val SOFT_DELIMITERS = charArrayOf('，', '、', ',', '：', ':', '—')

        /**
         * 返回可切开的下标（含该标点），-1 表示还不够一句。
         * 纯函数，便于单测覆盖「逗号不切/长句才切逗号/英文句点也切」。
         */
        internal fun findSplitIndex(sb: CharSequence): Int {
            for (i in sb.indices) {
                if (sb[i] in HARD_DELIMITERS) return i
            }
            if (sb.length < LONG_SENTENCE_CHARS) return -1
            for (i in sb.indices) {
                if (sb[i] in SOFT_DELIMITERS) return i
            }
            return -1
        }
    }
}