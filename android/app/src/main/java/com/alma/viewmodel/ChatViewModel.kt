package com.alma.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alma.data.model.ChatMessageReply
import com.alma.data.remote.ApiClient
import com.alma.data.repository.ChatRepository
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 陪伴对话状态。 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val tokenStore = TokenStore(app)
    private val repo = ChatRepository(ApiClient.create(tokenStore))

    fun sendMessage(
        content: String,
        inputType: String = "text",
        onReply: (ChatMessageReply) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                onReply(repo.sendMessage(content, inputType))
            } catch (e: Exception) {
                onError(e.message ?: "知叙有点走神，稍等我们再聊")
            }
        }
    }
}