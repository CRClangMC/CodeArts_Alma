package com.alma.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.alma.data.remote.ApiClient
import com.alma.data.repository.LifeRepository
import com.alma.databinding.ActivityLifeAssistantBinding
import com.alma.speech.TtsManager
import com.alma.ui.common.TouchTargetHelper
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 生活助手页：天气 / 时间结果口语化播报（spec 5.4）。 */
class LifeAssistantActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLifeAssistantBinding
    private lateinit var tts: TtsManager
    private lateinit var repository: LifeRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLifeAssistantBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = LifeRepository(ApiClient.create(TokenStore(this)))
        tts = TtsManager(this)
        TouchTargetHelper.ensureMinTouch(binding.weatherButton)
        TouchTargetHelper.ensureMinTouch(binding.timeButton)

        binding.weatherButton.setOnClickListener { queryWeather() }
        binding.timeButton.setOnClickListener { queryTime() }
    }

    private fun queryWeather() {
        val city = binding.cityInput.text?.toString().orEmpty().trim()
        lifecycleScope.launch {
            val text = try {
                repository.weather(city.ifEmpty { null })?.speechText
                    ?: "这会儿查不到天气，过会儿再帮您看"
            } catch (e: Exception) {
                "这会儿查不到天气，过会儿再帮您看"
            }
            binding.resultText.text = text
            tts.speak(text)
        }
    }

    private fun queryTime() {
        lifecycleScope.launch {
            val text = try {
                repository.time()?.speechText ?: "暂时看不到准确时间呢"
            } catch (e: Exception) {
                val now = java.text.SimpleDateFormat("yyyy年MM月dd日 HH点mm分", java.util.Locale.CHINA)
                    .format(java.util.Date())
                "现在是$now。"
            }
            binding.resultText.text = text
            tts.speak(text)
        }
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}