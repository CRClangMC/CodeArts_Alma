package com.alma.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.alma.data.remote.ApiClient
import com.alma.data.repository.MemoryRepository
import com.alma.databinding.ActivitySettingsBinding
import com.alma.ui.common.TouchTargetHelper
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 设置页（家属协助）：维护偏好称呼（spec 3.1 / 5.6）。 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var repository: MemoryRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = MemoryRepository(ApiClient.create(TokenStore(this)))
        TouchTargetHelper.ensureMinTouch(binding.saveButton)

        lifecycleScope.launch {
            try {
                repository.getProfile()?.preferredName?.let { binding.nameInput.setText(it) }
            } catch (e: Exception) {
                // 读取失败不阻断，用户可重新填写
            }
        }

        binding.saveButton.setOnClickListener {
            val name = binding.nameInput.text?.toString().orEmpty().trim()
            if (name.isEmpty()) {
                Toast.makeText(this, "请先填写称呼", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                try {
                    repository.updateName(name)
                    Toast.makeText(this@SettingsActivity, "已保存，知叙记住啦", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@SettingsActivity, "保存失败，请稍后再试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}