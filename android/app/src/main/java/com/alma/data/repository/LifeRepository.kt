package com.alma.data.repository

import com.alma.data.model.TimeReply
import com.alma.data.model.TimeRequest
import com.alma.data.model.WeatherReply
import com.alma.data.model.WeatherRequest
import com.alma.data.remote.AlmaApiService

/** 生活助手仓库（天气 / 时间）。 */
class LifeRepository(private val api: AlmaApiService) {

    suspend fun weather(location: String?): WeatherReply? {
        return api.weather(WeatherRequest(location)).data
    }

    suspend fun time(): TimeReply? {
        return api.currentTime(TimeRequest()).data
    }
}