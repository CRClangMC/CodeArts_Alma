package com.alma.system

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.alma.R

/**
 * 家属端高优告警通知（第四轮）：震动 + 响铃 + 全屏提醒，App 在后台也弹。
 *
 * 使用独立 channel（`IMPORTANCE_HIGH`）+ `CATEGORY_ALARM`；通知权限未授予时静默降级。
 * 点击通知进入的目标页由调用方传入（老人端 `MainActivity` / 家长端 `FamilyMainActivity`），
 * 共享层不直接引用任一端的 Activity。
 */
class FamilyAlertNotifier(
    context: Context,
    private val targetActivity: Class<out Activity>
) {

    private val appContext = context.applicationContext

    fun notify(alert: FamilyAlert) {
        ensureChannel()
        val contentIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE,
            Intent(appContext, targetActivity).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alma)
            .setContentTitle("家人可能需要您：${alert.signal}")
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(VIBRATION_PATTERN)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(contentIntent, true)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(appContext)
                .notify(NOTIFY_ID, notification)
            android.util.Log.i(TAG, "notify shown signal=${signalLabel(alert.signal)}")
        } catch (e: SecurityException) {
            android.util.Log.w(TAG, "notify denied signal=${signalLabel(alert.signal)}")
        }
    }

    /** 仅记录白名单内的信号类型，不记告警正文。 */
    private fun signalLabel(signal: String): String = when (signal) {
        "fall", "sos", "inactive_long", "abnormal_schedule", "holiday", "emotion_fluctuation" -> signal
        else -> "other"
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = VIBRATION_PATTERN
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
        )
    }

    companion object {
        private const val TAG = "family.notify"
        const val CHANNEL_ID = "alma_family_alert"
        private const val CHANNEL_NAME = "家人紧急提醒"
        private const val NOTIFY_ID = 2202
        private const val REQUEST_CODE = 2203
        private val VIBRATION_PATTERN = longArrayOf(0, 800, 400, 800)
    }
}