package com.alma.tool.local

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.alma.R
import java.util.Calendar

/**
 * 本地提醒调度：闹钟 / 吃药 / 日程统一走 `AlarmManager` + 高优通知。
 *
 * R9-T2：新增 [cancel]，与 [schedule] 共用同一 `PendingIntent` 组件与 `requestCode`，
 * 保证「删掉提醒」能同时撤掉系统闹钟与已弹出的通知（只删库不撤闹钟＝到点仍响）。
 * 吃药提醒原来自建一套 `PendingIntent`，已收敛到此处，避免两套调度无法互相取消。
 */
class LocalAlarmScheduler(private val context: Context) {

    /** 计算下一次触发时间（今天已过则顺延到明天）。 */
    fun nextTriggerAt(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis

    /** 登记一条本地提醒，返回是否成功。`requestCode` 用于区分多条提醒，同时作为通知 id。 */
    fun schedule(
        requestCode: Int,
        type: String,
        title: String,
        hour: Int,
        minute: Int
    ): Boolean {
        val triggerAt = nextTriggerAt(hour, minute)
        val pending = pendingIntent(requestCode, type, title)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarm.canScheduleExactAlarms()) {
                alarm.set(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "schedule failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * 撤销一条提醒：`AlarmManager.cancel` + `PendingIntent.cancel` + 通知 `cancel`。
     * 返回是否成功；失败只记日志，**不回滚已删的库记录**（避免「库没删成、钟还在响」）。
     */
    fun cancel(requestCode: Int): Boolean {
        return try {
            val pending = PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, AlarmNotifyReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.cancel(pending)
            pending.cancel()
            NotificationManagerCompat.from(context).cancel(requestCode)
            true
        } catch (e: Exception) {
            Log.w(TAG, "cancel failed code=$requestCode: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun pendingIntent(requestCode: Int, type: String, title: String): PendingIntent =
        Intent(context, AlarmNotifyReceiver::class.java).apply {
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_TYPE, type)
            putExtra(EXTRA_REQUEST_CODE, requestCode)
        }.let {
            PendingIntent.getBroadcast(
                context,
                requestCode,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

    companion object {
        const val EXTRA_TITLE = "alarm_title"
        const val EXTRA_TYPE = "alarm_type"
        const val EXTRA_REQUEST_CODE = "alarm_request_code"
        const val CHANNEL_ALARM = "alma_alarm"
        private const val TAG = "alarm.scheduler"
    }
}

/** 闹钟 / 吃药 / 日程到点通知：高优、响铃、锁屏可见。通知 id 与 `requestCode` 一致，便于撤销。 */
class AlarmNotifyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(LocalAlarmScheduler.EXTRA_TITLE) ?: "到点啦"
        val type = intent.getStringExtra(LocalAlarmScheduler.EXTRA_TYPE) ?: ReminderStore.TYPE_ALARM
        val requestCode = intent.getIntExtra(LocalAlarmScheduler.EXTRA_REQUEST_CODE, title.hashCode())
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    LocalAlarmScheduler.CHANNEL_ALARM,
                    "闹钟提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { enableVibration(true) }
            )
        }
        val notificationTitle = when (type) {
            ReminderStore.TYPE_MEDICATION -> "该吃药啦"
            ReminderStore.TYPE_SCHEDULE -> "该办事啦"
            else -> "闹钟响啦"
        }
        val notificationText = when (type) {
            ReminderStore.TYPE_MEDICATION -> "记得吃$title，照顾好自己。"
            else -> title
        }
        val notification = NotificationCompat.Builder(context, LocalAlarmScheduler.CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_alma)
            .setContentTitle(notificationTitle)
            .setContentText(notificationText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(requestCode, notification)
        } catch (_: SecurityException) {
            // 通知权限未授予：提醒本身已登记，此处静默跳过
        }
    }
}