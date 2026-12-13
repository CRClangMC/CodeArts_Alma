package com.alma.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** 语音播报：对每条回执统一朗读（spec 5.6-5）。 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener {

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext, this)
    private var ready = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.SIMPLIFIED_CHINESE
            tts.setSpeechRate(0.9f)
            ready = true
        }
    }

    fun speak(text: String) {
        if (ready && text.isNotBlank()) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alma")
        }
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}