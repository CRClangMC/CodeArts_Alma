package com.alma.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.alma.R
import com.alma.databinding.ActivityHomeBinding
import com.alma.speech.TtsManager
import com.alma.ui.common.TouchTargetHelper

/** 首页：居中超大语音入口 + 关怀提醒 / 生活助手 / 设置（spec 5.6）。 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var tts: TtsManager

    private val requestMic =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, getString(R.string.permission_mic_tip), Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = TtsManager(this)

        binding.greeting.text = getString(R.string.home_greeting)
        TouchTargetHelper.ensureMinTouch(binding.voiceButton)
        TouchTargetHelper.ensureMinTouch(binding.reminderButton)
        TouchTargetHelper.ensureMinTouch(binding.lifeButton)
        TouchTargetHelper.ensureMinTouch(binding.settingsButton)

        tts.speak(getString(R.string.home_greeting))

        binding.voiceButton.setOnClickListener {
            startActivity(Intent(this, ChatActivity::class.java))
        }
        binding.reminderButton.setOnClickListener {
            startActivity(Intent(this, ReminderActivity::class.java))
        }
        binding.lifeButton.setOnClickListener {
            startActivity(Intent(this, LifeAssistantActivity::class.java))
        }
        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}