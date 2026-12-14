package com.alma.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.alma.R
import com.alma.data.repository.EventRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 摔倒守护闭环（spec 5.12-A / 5.12.3-2）。
 *
 * 判定链：传感器疑似摔倒 → 悬浮窗 10s 倒计时（可点「我没事」取消）
 * → 取消：上报 `events/fall(status=已取消, triggered_emergency=false)`，不通知家属；
 * → 超时：上报 `events/fall(status=已确认, triggered_emergency=true)` + 引导拨打 120。
 *
 * 安全约束：**禁止单次疑似直接呼叫**，必须经过 10s 可取消倒数（误报抑制）。
 * 悬浮窗权限缺失时降级为高优先级通知 + Toast，流程照常可取消。
 */
class FallGuardCoordinator(
    private val context: Context,
    private val eventRepository: EventRepository,
    private val countdownSeconds: Int = 10,
    /** 传感器拦截触发回调（S13 上报 shouchang-trigger type=传感器拦截）。 */
    private val onSensorEmergency: () -> Unit = {}
) {

    private val overlay = OverlayManager(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var countdownJob: Job? = null
    private var watching = false

    /** 单次疑似是否已给出结论（取消或已确认），防止重复上报。 */
    @Volatile
    private var resolved = true

    val isWatching: Boolean get() = watching

    /** 开启传感器监听；调用方负责说明用途（默认不开启）。 */
    fun startWatch() {
        if (watching) return
        watching = true
        detector.start()
        if (!overlay.canDrawOverlays()) {
            notifyUser("提醒小提示", "开启悬浮提醒后，摔倒倒数在桌面也能大字提示您")
        }
    }

    fun stopWatch() {
        watching = false
        detector.stop()
        countdownJob?.cancel()
        countdownJob = null
        resolved = true
        overlay.hide()
    }

    fun release() {
        stopWatch()
        scope.cancel()
    }

    private val detector = SensorFallDetector(context) { accelPeak, gyroPeak ->
        onFallSuspected(accelPeak, gyroPeak)
    }

    private fun onFallSuspected(accelPeak: Float, gyroPeak: Float) {
        if (countdownJob?.isActive == true) return
        resolved = false
        val overlayShown = overlay.show(
            title = "您还好吗？",
            message = "",
            actionLabel = "我没事",
            onAction = { cancelFall(accelPeak, gyroPeak) }
        )
        if (!overlayShown) {
            notifyUser(
                "您还好吗？",
                "如果没事请回到应用点「我没事」；${countdownSeconds} 秒后我会通知家人"
            )
        }
        startCountdown(accelPeak, gyroPeak)
    }

    private fun startCountdown(accelPeak: Float, gyroPeak: Float) {
        countdownJob = scope.launch {
            var remain = countdownSeconds
            while (remain > 0) {
                overlay.updateMessage(
                    "${remain} 秒后如果还没反应，我就通知家里人。\n如果没事，请点「我没事」。"
                )
                delay(ONE_SECOND_MS)
                remain -= 1
            }
            overlay.hide()
            confirmEmergency(accelPeak, gyroPeak)
        }
    }

    /** 用户点「我没事」：记误报，不通知家属。 */
    private fun cancelFall(accelPeak: Float, gyroPeak: Float) {
        if (resolved) return
        resolved = true
        countdownJob?.cancel()
        countdownJob = null
        overlay.hide()
        Toast.makeText(context, "好的，已取消，您慢一点", Toast.LENGTH_LONG).show()
        scope.launch {
            reportSafely(accelPeak, gyroPeak, FALL_STATUS_CANCELLED, triggeredEmergency = false)
        }
    }

    /** 倒计时结束：上报紧急并引导拨号（不自动外拨，避免误报）。 */
    private fun confirmEmergency(accelPeak: Float, gyroPeak: Float) {
        if (resolved) return
        resolved = true
        countdownJob = null
        scope.launch {
            reportSafely(accelPeak, gyroPeak, FALL_STATUS_CONFIRMED, triggeredEmergency = true)
        }
        onSensorEmergency()
        val shown = overlay.show(
            title = "已经在帮您联系家人",
            message = "如果情况紧急，可以马上拨打 120",
            actionLabel = "帮我打 120",
            onAction = { dialEmergency() }
        )
        if (!shown) {
            notifyUser("已经在帮您联系家人", "如果情况紧急，请马上拨打 120")
        }
    }

    private suspend fun reportSafely(
        accelPeak: Float,
        gyroPeak: Float,
        status: String,
        triggeredEmergency: Boolean
    ) {
        try {
            eventRepository.reportFall(
                detectedAt = nowIso(),
                accelPeak = accelPeak,
                gyroPeak = gyroPeak,
                status = status,
                triggeredEmergency = triggeredEmergency
            )
        } catch (e: Exception) {
            // 上报失败不阻断本地急救提示；S13 由 PendingEventQueue 补发
            Log.w(TAG, "fall event report failed, keep local guard flow", e)
        }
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

    private fun notifyUser(title: String, message: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Toast.makeText(context, "$title\n$message", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alma)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFY_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "fall guard notification rejected", e)
            Toast.makeText(context, "$title\n$message", Toast.LENGTH_LONG).show()
        }
    }

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())

    companion object {
        private const val TAG = "fall.guard"
        private const val ONE_SECOND_MS = 1_000L
        private const val EMERGENCY_NUMBER = "120"
        private const val FALL_STATUS_CANCELLED = "已取消"
        private const val FALL_STATUS_CONFIRMED = "已确认"
        private const val CHANNEL_ID = "alma_fall_guard"
        private const val CHANNEL_NAME = "摔倒守护"
        private const val NOTIFY_ID = 1201
    }
}