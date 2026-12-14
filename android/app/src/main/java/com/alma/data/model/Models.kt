package com.alma.data.model

import com.google.gson.annotations.SerializedName

/** 后端统一成功响应体 { data: ... } */
data class ApiResponse<T>(
    @SerializedName("data") val data: T?
)

data class LoginRequest(
    @SerializedName("username") val username: String,
    @SerializedName("password") val password: String,
    /** 端类型：家长端固定 "family"；老人端为 null（Gson 不序列化 null，不改变旧请求语义）。 */
    @SerializedName("client_type") val clientType: String? = null
)

data class TokenData(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("token_type") val tokenType: String,
    @SerializedName("expires_in") val expiresIn: Int,
    @SerializedName("role") val role: String? = null
)

/** 当前使用者基础信息（GET /auth/me，不含姓名/手机号明文）。 */
data class MeResponse(
    @SerializedName("user_id") val userId: String? = null,
    @SerializedName("username") val username: String? = null,
    @SerializedName("preferred_name") val preferredName: String? = null,
    @SerializedName("role") val role: String? = null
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

/** 会话归档（POST /memory/archive）：客户端提交对话文本，服务端提炼摘要并清空 Redis 会话。 */
data class ArchiveRequest(
    @SerializedName("dialog") val dialog: String
)

data class ArchiveResponse(
    @SerializedName("archived") val archived: Boolean = false,
    @SerializedName("summary") val summary: String? = null
)

/** 家属同步隐私开关（GET/PUT /family/privacy）。 */
data class PrivacySettingDto(
    @SerializedName("share_itinerary") val shareItinerary: Boolean = false,
    @SerializedName("share_summary") val shareSummary: Boolean = false
)

/** 家属端：按老人账号用户名绑定（POST /family/bind）。 */
data class BindElderRequest(
    @SerializedName("elder_username") val elderUsername: String
)

data class BindElderResult(
    @SerializedName("elder_id") val elderId: String,
    @SerializedName("elder_username") val elderUsername: String,
    @SerializedName("created") val created: Boolean = false
)

/** 家属端：已绑定老人列表项（GET /family/elders）。 */
data class ElderItem(
    @SerializedName("elder_id") val elderId: String,
    @SerializedName("elder_username") val elderUsername: String
)

data class ElderListResponse(
    @SerializedName("items") val items: List<ElderItem>? = null
)

/** 家属端：老人近况（GET /family/elders/{id}/overview，按隐私开关裁剪）。 */
data class ElderOverviewDto(
    @SerializedName("elder_id") val elderId: String,
    @SerializedName("elder_username") val elderUsername: String,
    @SerializedName("protected") val isProtected: Boolean = true,
    @SerializedName("share_itinerary") val shareItinerary: Boolean = false,
    @SerializedName("share_summary") val shareSummary: Boolean = false,
    @SerializedName("summaries") val summaries: List<String>? = null
)

data class UnbindResult(
    @SerializedName("removed") val removed: Boolean = false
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
/** 工具调用回执（POST /events/tool-call，client_event_id 幂等）。 */
data class ToolCallReceiptRequest(
    @SerializedName("tool_name") val toolName: String,
    @SerializedName("arguments") val arguments: Map<String, Any?>,
    @SerializedName("result_status") val resultStatus: String,
    @SerializedName("client_event_id") val clientEventId: String
)
/** 疑似摔倒上报（POST /events/fall，status ∈ {疑似,已确认,已取消}）。 */
data class FallEventRequest(
    @SerializedName("detected_at") val detectedAt: String,
    @SerializedName("accel_peak") val accelPeak: Float,
    @SerializedName("gyro_peak") val gyroPeak: Float? = null,
    @SerializedName("status") val status: String,
    @SerializedName("triggered_emergency") val triggeredEmergency: Boolean = false
)

/** 识图点击审计（POST /events/vision-tap，仅脱敏结论，不传原图）。 */
data class VisionTapAuditRequest(
    @SerializedName("trigger_at") val triggerAt: String,
    @SerializedName("target_screen") val targetScreen: String,
    @SerializedName("recognized_element") val recognizedElement: String,
    @SerializedName("confidence") val confidence: Float,
    @SerializedName("action") val action: String,
    @SerializedName("dial_number") val dialNumber: String = "10086",
    @SerializedName("result_status") val resultStatus: String,
    @SerializedName("interrupted_by_user") val interruptedByUser: Boolean = false,
    @SerializedName("screenshot_ref") val screenshotRef: String? = null
)
/** 守常触发上报（POST /events/shouchang-trigger，仅类型/时间/是否通知，不含隐私原文）。 */
data class ShouchangTriggerRequest(
    @SerializedName("trigger_type") val triggerType: String,
    @SerializedName("source") val source: String,
    @SerializedName("detected_at") val detectedAt: String,
    @SerializedName("notified_family") val notifiedFamily: Boolean = true,
    @SerializedName("cooldown_until") val cooldownUntil: String? = null
)

/** 心跳上报（POST /events/heartbeat）。 */
data class HeartbeatRequest(
    @SerializedName("last_interaction_at") val lastInteractionAt: String,
    @SerializedName("device_id") val deviceId: String? = null
)

/** 心跳状态（GET /events/heartbeat/status），用于后端校准超时告警。 */
data class HeartbeatStatus(
    @SerializedName("need_alert") val needAlert: Boolean,
    @SerializedName("hours_since") val hoursSince: Double?,
    @SerializedName("last_interaction_at") val lastInteractionAt: String?
)