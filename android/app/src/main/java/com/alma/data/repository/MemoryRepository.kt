package com.alma.data.repository

import com.alma.data.model.ProfileDto
import com.alma.data.model.SummaryItem
import com.alma.data.remote.AlmaApiService

/** 记忆与画像仓库。 */
class MemoryRepository(private val api: AlmaApiService) {

    suspend fun getProfile(): ProfileDto? = api.getProfile().data

    suspend fun updateName(name: String): ProfileDto? {
        val body = mapOf<String, Any?>("preferred_name" to name)
        return api.updateProfile(body).data
    }

    suspend fun summaries(limit: Int = 20): List<SummaryItem> {
        return api.getSummaries(limit).data?.items ?: emptyList()
    }
}