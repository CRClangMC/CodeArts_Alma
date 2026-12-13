package com.alma.data.repository

import com.alma.data.model.ChatMessageReply
import com.alma.data.model.ChatMessageRequest
import com.alma.data.remote.AlmaApiService

/** 陪伴对话仓库。 */
class ChatRepository(private val api: AlmaApiService) {
    suspend fun sendMessage(content: String, inputType: String = "text"): ChatMessageReply {
        val response = api.sendMessage(ChatMessageRequest(content, inputType))
        return response.data ?: throw IllegalStateException("empty reply")
    }
}