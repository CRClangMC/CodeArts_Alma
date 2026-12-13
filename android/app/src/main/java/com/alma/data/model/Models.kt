package com.alma.data.model

import com.google.gson.annotations.SerializedName

/** 后端统一成功响应体 { data: ... } */
data class ApiResponse<T>(
    @SerializedName("data") val data: T?
)

data class LoginRequest(
    @SerializedName("username") val username: String,
    @SerializedName("password") val password: String
)

data class TokenData(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("token_type") val tokenType: String,
    @SerializedName("expires_in") val expiresIn: Int
)

data class ChatMessageRequest(
    @SerializedName("content") val content: String,
    @SerializedName("input_type") val inputType: String = "text"
)

data class ChatMessageReply(
    @SerializedName("reply_text") val replyText: String,
    @SerializedName("reply_voice_hint") val replyVoiceHint: String,
    @SerializedName("trace_id") val traceId: String
)

data class ProfileDto(
    @SerializedName("preferred_name") val preferredName: String?,
    @SerializedName("recent_topics") val recentTopics: List<String>?,
    @SerializedName("unfinished_topic") val unfinishedTopic: String?,
    @SerializedName("emotional_baseline") val emotionalBaseline: String?
)

data class SummaryItem(
    @SerializedName("summary") val summary: String,
    @SerializedName("created_at") val createdAt: String
)

data class SummaryListResponse(
    @SerializedName("items") val items: List<SummaryItem>?
)

data class WeatherRequest(
    @SerializedName("location") val location: String?
)

data class WeatherRaw(
    @SerializedName("temperature") val temperature: String?,
    @SerializedName("condition") val condition: String?,
    @SerializedName("humidity") val humidity: String?,
    @SerializedName("wind") val wind: String?,
    @SerializedName("location") val location: String?
)

data class WeatherReply(
    @SerializedName("speech_text") val speechText: String,
    @SerializedName("raw") val raw: WeatherRaw?
)

data class TimeRequest(
    @SerializedName("placeholder") val placeholder: String? = null
)

data class TimeReply(
    @SerializedName("speech_text") val speechText: String,
    @SerializedName("iso_datetime") val isoDatetime: String?,
    @SerializedName("weekday") val weekday: String?,
    @SerializedName("date_text") val dateText: String?
)

data class NotificationItem(
    @SerializedName("notification_id") val notificationId: String,
    @SerializedName("signal_type") val signalType: String,
    @SerializedName("summary") val summary: String,
    @SerializedName("created_at") val createdAt: String,
    @SerializedName("notified") val notified: Boolean
)

data class NotificationListResponse(
    @SerializedName("items") val items: List<NotificationItem>?
)

data class AckResponse(
    @SerializedName("notification_id") val notificationId: String,
    @SerializedName("notified") val notified: Boolean
)

data class ErrorBody(
    @SerializedName("code") val code: String?,
    @SerializedName("message") val message: String?,
    @SerializedName("trace_id") val traceId: String?
)