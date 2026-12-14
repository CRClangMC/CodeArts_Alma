package com.alma.data.remote

import com.alma.data.model.AckResponse
import com.alma.data.model.ApiResponse
import com.alma.data.model.ArchiveRequest
import com.alma.data.model.ArchiveResponse
import com.alma.data.model.BindElderRequest
import com.alma.data.model.BindElderResult
import com.alma.data.model.ChatMessageReply
import com.alma.data.model.ChatMessageRequest
import com.alma.data.model.ElderListResponse
import com.alma.data.model.ElderOverviewDto
import com.alma.data.model.FallEventRequest
import com.alma.data.model.HeartbeatRequest
import com.alma.data.model.HeartbeatStatus
import com.alma.data.model.LoginRequest
import com.alma.data.model.MeResponse
import com.alma.data.model.NotificationListResponse
import com.alma.data.model.ProfileDto
import com.alma.data.model.PrivacySettingDto
import com.alma.data.model.ShouchangTriggerRequest
import com.alma.data.model.SummaryListResponse
import com.alma.data.model.TimeReply
import com.alma.data.model.TimeRequest
import com.alma.data.model.TokenData
import com.alma.data.model.ToolCallReceiptRequest
import com.alma.data.model.UnbindResult
import com.alma.data.model.VisionTapAuditRequest
import com.alma.data.model.WeatherReply
import com.alma.data.model.WeatherRequest
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** 后端 REST 接口定义（与 design 2.2.2 对齐）。 */
interface AlmaApiService {

    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): ApiResponse<TokenData>

    @GET("api/v1/auth/me")
    suspend fun getMe(): ApiResponse<MeResponse>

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

    @POST("api/v1/memory/archive")
    suspend fun archiveMemory(@Body body: ArchiveRequest): ApiResponse<ArchiveResponse>

    @GET("api/v1/family/privacy")
    suspend fun getPrivacy(): ApiResponse<PrivacySettingDto>

    @PUT("api/v1/family/privacy")
    suspend fun updatePrivacy(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): ApiResponse<PrivacySettingDto>

    @POST("api/v1/family/bind")
    suspend fun bindElder(@Body body: BindElderRequest): ApiResponse<BindElderResult>

    @GET("api/v1/family/elders")
    suspend fun listElders(): ApiResponse<ElderListResponse>

    @DELETE("api/v1/family/elders/{id}")
    suspend fun unbindElder(@Path("id") id: String): ApiResponse<UnbindResult>

    @GET("api/v1/family/elders/{id}/overview")
    suspend fun elderOverview(@Path("id") id: String): ApiResponse<ElderOverviewDto>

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

    @POST("api/v1/events/tool-call")
    suspend fun reportToolCall(
        @Body body: ToolCallReceiptRequest
    ): ApiResponse<Map<String, Any?>>

    @POST("api/v1/events/fall")
    suspend fun reportFall(
        @Body body: FallEventRequest
    ): ApiResponse<Map<String, Any?>>

    @POST("api/v1/events/vision-tap")
    suspend fun reportVisionTap(
        @Body body: VisionTapAuditRequest
    ): ApiResponse<Map<String, Any?>>

    @POST("api/v1/events/shouchang-trigger")
    suspend fun reportTrigger(
        @Body body: ShouchangTriggerRequest
    ): ApiResponse<Map<String, Any?>>

    @POST("api/v1/events/heartbeat")
    suspend fun reportHeartbeat(
        @Body body: HeartbeatRequest
    ): ApiResponse<Map<String, Any?>>

    @GET("api/v1/events/heartbeat/status")
    suspend fun heartbeatStatus(): ApiResponse<HeartbeatStatus>
}