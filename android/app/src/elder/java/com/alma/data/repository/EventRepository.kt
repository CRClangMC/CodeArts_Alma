package com.alma.data.repository

import com.alma.data.model.FallEventRequest
import com.alma.data.model.HeartbeatRequest
import com.alma.data.model.HeartbeatStatus
import com.alma.data.model.ShouchangTriggerRequest
import com.alma.data.model.ToolCallReceiptRequest
import com.alma.data.model.VisionTapAuditRequest
import com.alma.data.remote.AlmaApiService

/**
 * 事件上报仓库：
 * - 工具回执以 client_event_id 幂等（spec 5.11-6）；
 * - 摔倒/识图审计仅上报脱敏结论（spec 5.12-15）。
 */
class EventRepository(private val api: AlmaApiService) {

    suspend fun reportToolCall(
        toolName: String,
        arguments: Map<String, Any?>,
        resultStatus: String,
        clientEventId: String
    ) {
        api.reportToolCall(
            ToolCallReceiptRequest(
                toolName = toolName,
                arguments = arguments,
                resultStatus = resultStatus,
                clientEventId = clientEventId
            )
        )
    }

    /** 摔倒事件：取消传 status=已取消 且 triggered_emergency=false；超时传 已确认 + true。 */
    suspend fun reportFall(
        detectedAt: String,
        accelPeak: Float,
        gyroPeak: Float?,
        status: String,
        triggeredEmergency: Boolean
    ) {
        api.reportFall(
            FallEventRequest(
                detectedAt = detectedAt,
                accelPeak = accelPeak,
                gyroPeak = gyroPeak,
                status = status,
                triggeredEmergency = triggeredEmergency
            )
        )
    }

    /** 识图点击审计：action 固定与后端白名单一致，screenshot_ref 为空表示不存原图。 */
    suspend fun reportVisionTap(
        triggerAt: String,
        targetScreen: String,
        recognizedElement: String,
        confidence: Float,
        action: String,
        dialNumber: String,
        resultStatus: String,
        interruptedByUser: Boolean,
        screenshotRef: String?
    ) {
        api.reportVisionTap(
            VisionTapAuditRequest(
                triggerAt = triggerAt,
                targetScreen = targetScreen,
                recognizedElement = recognizedElement,
                confidence = confidence,
                action = action,
                dialNumber = dialNumber,
                resultStatus = resultStatus,
                interruptedByUser = interruptedByUser,
                screenshotRef = screenshotRef
            )
        )
    }

    /** 守常触发：仅上报类型/来源/时间/是否通知，不含隐私原文（spec 5.13-9）。 */
    suspend fun reportTrigger(
        triggerType: String,
        source: String,
        detectedAt: String,
        notifiedFamily: Boolean,
        cooldownUntil: String?
    ) {
        api.reportTrigger(
            ShouchangTriggerRequest(
                triggerType = triggerType,
                source = source,
                detectedAt = detectedAt,
                notifiedFamily = notifiedFamily,
                cooldownUntil = cooldownUntil
            )
        )
    }

    suspend fun reportHeartbeat(lastInteractionAt: String, deviceId: String?) {
        api.reportHeartbeat(
            HeartbeatRequest(lastInteractionAt = lastInteractionAt, deviceId = deviceId)
        )
    }

    suspend fun heartbeatStatus(): HeartbeatStatus? = api.heartbeatStatus().data
}