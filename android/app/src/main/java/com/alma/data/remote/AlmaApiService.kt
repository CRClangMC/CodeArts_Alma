package com.alma.data.remote

import com.alma.data.model.AckResponse
import com.alma.data.model.ApiResponse
import com.alma.data.model.ChatMessageReply
import com.alma.data.model.ChatMessageRequest
import com.alma.data.model.LoginRequest
import com.alma.data.model.NotificationListResponse
import com.alma.data.model.ProfileDto
import com.alma.data.model.SummaryListResponse
import com.alma.data.model.TimeReply
import com.alma.data.model.TimeRequest
import com.alma.data.model.TokenData
import com.alma.data.model.WeatherReply
import com.alma.data.model.WeatherRequest
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** 后端 REST 接口定义（与 design 2.2.2 对齐）。 */
interface AlmaApiService {

    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): ApiResponse<TokenData>

    @POST("api/v1/chat/message")
    suspend fun sendMessage(@Body body: ChatMessageRequest): ApiResponse<ChatMessageReply>

    @GET("api/v1/memory/profile")
    suspend fun getProfile(): ApiResponse<ProfileDto>

    @PUT("api/v1/memory/profile")
    suspend fun updateProfile(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): ApiResponse<ProfileDto>

    @GET("api/v1/memory/summaries")
    suspend fun getSummaries(@Query("limit") limit: Int = 20): ApiResponse<SummaryListResponse>

    @POST("api/v1/life/weather")
    suspend fun weather(@Body body: WeatherRequest): ApiResponse<WeatherReply>

    @POST("api/v1/life/time")
    suspend fun currentTime(@Body body: TimeRequest): ApiResponse<TimeReply>

    @GET("api/v1/shouchang/notifications")
    suspend fun notifications(
        @Query("only_unread") onlyUnread: Boolean = true
    ): ApiResponse<NotificationListResponse>

    @POST("api/v1/shouchang/notifications/{id}/ack")
    suspend fun ack(@Path("id") id: String): ApiResponse<AckResponse>
}