package com.alma.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.alma.R
import com.alma.databinding.ActivityChatBinding
import com.alma.speech.SpeechRecognizerManager
import com.alma.speech.TtsManager
import com.alma.ui.common.ElderTheme
import com.alma.ui.common.TouchTargetHelper
import com.alma.viewmodel.ChatViewModel

/** 对话页：大字气泡 + 语音 / 文字双入口 + 自动 TTS 播报（spec 5.6-1/2）。 */
class ChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatBinding
    private val viewModel: ChatViewModel by viewModels()
    private lateinit var tts: TtsManager
    private lateinit var recognizer: SpeechRecognizerManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        tts = TtsManager(this)
        TouchTargetHelper.ensureMinTouch(binding.voiceButton)
        TouchTargetHelper.ensureMinTouch(binding.sendButton)

        recognizer = SpeechRecognizerManager(
            this,
            onResult = { text ->
                runOnUiThread {
                    binding.input.setText(text)
                    submit(text, "voice")
                }
            },
            onError = { message ->
                runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
            }
        )

        binding.sendButton.setOnClickListener {
            val text = binding.input.text?.toString().orEmpty().trim()
            if (text.isNotEmpty()) {
                binding.input.setText("")
                submit(text, "text")
            }
        }
        binding.voiceButton.setOnClickListener { recognizer.startListening() }

        addBubble(getString(R.string.home_greeting), isUser = false)
    }

    private fun submit(text: String, inputType: String) {
        addBubble(text, isUser = true)
        viewModel.sendMessage(
            text,
            inputType,
            onReply = { reply ->
                runOnUiThread {
                    addBubble(reply.replyText, isUser = false)
                    tts.speak(reply.replyText)
                }
            },
            onError = { message ->
                runOnUiThread {
                    addBubble(message, isUser = false)
                    tts.speak(message)
                }
            }
        )
    }

    private fun addBubble(text: String, isUser: Boolean) {
        val bubble = TextView(this)
        bubble.text = text
        bubble.textSize = ElderTheme.BODY_SP
        bubble.setTextColor(
            ContextCompat.getColor(
                this,
                if (isUser) R.color.alma_bubble_user_text else R.color.alma_bubble_bot_text
            )
        )
        bubble.setBackgroundResource(
            if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_bot
        )
        val padding = ElderTheme.dpToPx(this, 8)
        bubble.setPadding(padding * 2, padding, padding * 2, padding)

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.gravity = if (isUser) Gravity.END else Gravity.START
        val margin = ElderTheme.dpToPx(this, 8)
        params.setMargins(margin, margin, margin, margin)
        bubble.layoutParams = params

        binding.messageContainer.addView(bubble)
        binding.scroll.post { binding.scroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    override fun onDestroy() {
        recognizer.destroy()
        tts.shutdown()
        super.onDestroy()
    }
}