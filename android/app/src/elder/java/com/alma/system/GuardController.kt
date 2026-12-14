package com.alma.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.alma.data.remote.ApiClient
import com.alma.data.repository.EventRepository
import com.alma.util.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 守常三触发统一入口（spec 5.13）。
 *
 * 职责：本地冷却 → 脱敏上报 `events/shouchang-trigger` → 失败入待补发队列 → 本地大字/通知提示。
 * 三类触发：关键词拦截（文本）、传感器拦截（摔倒）、静音异常（长静音）、心跳超时（后台）。
 * 上报内容仅含类型/来源/时间/是否通知/冷却截止，不含手机号或对话原文（spec 5.13-9）。
 */
class GuardController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val repo = EventRepository(ApiClient.create(TokenStore(context)))
    private val prefs = GuardPrefs(context)
    private val queue = PendingEventQueue(context)
    private val overlay = OverlayManager(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    val guardEnabled: Boolean get() = prefs.guardEnabled

    fun setGuardEnabled(enabled: Boolean) {
        prefs.guardEnabled = enabled
    }

    fun onUserInteraction() {
        prefs.markInteraction()
    }

    /** 触发①：危急关键词（精确分句命中）。返回给老人听/看的温和文案。 */
    fun triggerKeyword(): String = trigger(
        type = TYPE_KEYWORD,
        source = SOURCE_TEXT,
        title = "已经在帮您联系家人",
        message = "别怕，我一直在。如果很紧急，可以马上打 120。"
    )

    /** 触发②：传感器疑似摔倒（由摔倒倒数确认后调用）。 */
    fun triggerSensor() {
        trigger(
            type = TYPE_SENSOR,
            source = SOURCE_SENSOR,
            title = "已经在帮您联系家人",
            message = "如果情况紧急，可以马上打 120。"
        )
    }

    /** 触发③：长静音异常。 */
    fun triggerSilence(): String = trigger(
        type = TYPE_SILENCE,
        source = SOURCE_RECORDING,
        title = "您那边好像没声音了",
        message = "需要我帮您联系家人吗？您可以松开手再说一次。"
    )

    /** 触发④：24h 心跳超时（后台服务调用）。 */
    fun triggerHeartbeat(hours: Double) {
        trigger(
            type = TYPE_HEARTBEAT,
            source = SOURCE_HEARTBEAT,
            title = "好久没听到您说话了",
            message = "已经告诉家里人，让他们来看看您。",
            extraLog = "hours=$hours"
        )
    }

    suspend fun flushPending() = queue.flush(repo)

    fun pendingCount(): Int = queue.size()

    /** 心跳上报失败时由后台服务落队列（重连补发）。 */
    fun enqueueHeartbeatForRetry(lastInteractionAt: String) {
        queue.enqueueHeartbeat(lastInteractionAt)
    }

    /** 供后台服务读取（24h 心跳判定）。 */
    fun lastInteractionAt(): Long = prefs.lastInteractionAt

    private fun trigger(
        type: String,
        source: String,
        title: String,
        message: String,
        extraLog: String? = null
    ): String {
        val now = System.currentTimeMillis()
        if (prefs.inCooldown(type, now)) {
            return "刚刚已经告诉家里人了，您别着急。"
        }
        prefs.markTriggered(type, now)
        val detectedAt = iso(now)
        val cooldownUntil = iso(now + GuardTriggerEvaluator.COOLDOWN_MILLIS)
        Log.i(TAG, "trigger type=$type source=$source ${extraLog.orEmpty()}")
        scope.launch {
            try {
                repo.reportTrigger(
                    triggerType = type,
                    source = source,
                    detectedAt = detectedAt,
                    notifiedFamily = true,
                    cooldownUntil = cooldownUntil
                )
            } catch (e: Exception) {
                // 离线/超时落本地队列，重连补发（spec 5.13.3-2）
                Log.w(TAG, "trigger report failed, enqueue for retry", e)
                queue.enqueueTrigger(type, source, detectedAt, cooldownUntil)
            }
        }
        mainHandler.post {
            val shown = overlay.show(
                title = title,
                message = message,
                actionLabel = "帮我打 120",
                onAction = { dialEmergency() }
            )
            if (!shown) {
                Toast.makeText(context, "$title\n$message", Toast.LENGTH_LONG).show()
            }
        }
        return message
    }

    private fun dialEmergency() {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$EMERGENCY_NUMBER")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "dial emergency failed", e)
            Toast.makeText(context, "没打开拨号，请手动拨打 $EMERGENCY_NUMBER", Toast.LENGTH_LONG).show()
        }
    }

    private fun iso(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(millis))

    companion object {
        private const val TAG = "guard.trigger"
        private const val EMERGENCY_NUMBER = "120"

        // 与后端 TriggerType / TriggerSource 枚举值严格一致（spec 6.7）
        const val TYPE_KEYWORD = "关键词拦截"
        const val TYPE_SENSOR = "传感器拦截"
        const val TYPE_HEARTBEAT = "心跳超时"
        const val TYPE_SILENCE = "静音异常"
        const val SOURCE_TEXT = "文本"
        const val SOURCE_SENSOR = "传感器"
        const val SOURCE_HEARTBEAT = "心跳"
        const val SOURCE_RECORDING = "录音"
    }
}