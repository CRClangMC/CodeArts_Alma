package com.alma.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.alma.R
import com.alma.ui.FamilyMainActivity
import com.alma.util.FamilyReconnectBackoff
import com.alma.util.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 家长端独立告警前台服务（R10-T5，design §4.1.6）。
 *
 * - `dataSync` 前台服务 + 低优常驻渠道，告警通知仍由 [FamilyAlertNotifier] 走独立高优渠道；
 * - 启动自检：已登录家长账号且本地 `hasBinding=true` 才建立 WS，未满足立即停止；
 * - 断线后按 [FamilyReconnectBackoff] 指数退避重连（1s→2s→…→30s 封顶）；
 * - 后端返回 `no_binding`：重置绑定标记并停止服务；
 * - 日志 `family.service` 只记启停原因、连接状态、重连次数/退避档位，绝不打印 token/WS URL。
 */
class FamilyAlertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var tokenStore: TokenStore
    private val notifier by lazy { FamilyAlertNotifier(this, FamilyMainActivity::class.java) }

    @Volatile
    private var client: FamilyAlertClient? = null

    @Volatile
    private var stopping = false

    private val reconnectLock = Any()
    private var reconnectScheduled = false
    private var reconnectJob: Job? = null
    private var attempt = 0

    override fun onCreate() {
        super.onCreate()
        tokenStore = TokenStore(this)
        isRunning = true
        Log.i(TAG, "family.service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.i(TAG, "family.service stop reason=action_stop")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        val reason = ineligibleReason()
        if (reason != null) {
            Log.i(TAG, "family.service stop reason=$reason")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (client == null) {
            attempt = 0
            connectNow()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopping = true
        reconnectJob?.cancel()
        reconnectJob = null
        client?.close()
        client = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        scope.cancel()
        isRunning = false
        Log.i(TAG, "family.service destroyed")
        super.onDestroy()
    }

    private fun ineligibleReason(): String? {
        if (tokenStore.getToken().isNullOrBlank()) return "no_token"
        if (tokenStore.getRole() != "family") return "not_family"
        if (!FamilyPrefs(this).hasBinding) return "no_binding_local"
        return null
    }

    private fun connectNow() {
        val c = client ?: FamilyAlertClient(this).also { client = it }
        Log.i(TAG, "family.service ws connect attempt=$attempt")
        c.connect(
            onAlert = { alert ->
                attempt = 0
                Log.i(TAG, "family.service alert received signal=${signalLabel(alert.signal)}")
                notifier.notify(alert)
            },
            onDisconnected = { scheduleReconnect() },
            onNoBinding = {
                Log.i(TAG, "family.service stop reason=no_binding")
                FamilyPrefs(this).hasBinding = false
                stopSelf()
            }
        )
    }

    private fun scheduleReconnect() {
        val delayMs: Long
        val nextAttempt: Int
        synchronized(reconnectLock) {
            if (stopping || reconnectScheduled) return
            reconnectScheduled = true
            delayMs = FamilyReconnectBackoff.nextDelayMs(attempt)
            nextAttempt = attempt + 1
            attempt = nextAttempt
        }
        Log.i(TAG, "family.service reconnect attempt=$nextAttempt delayMs=$delayMs")
        reconnectJob = scope.launch {
            try {
                delay(delayMs)
            } finally {
                synchronized(reconnectLock) { reconnectScheduled = false }
            }
            if (stopping) return@launch
            if (ineligibleReason() != null) {
                stopSelf()
                return@launch
            }
            connectNow()
        }
    }

    private fun startAsForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "家长端在后台保持与家人的守护连接"
                setShowBadge(false)
            }
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, FamilyMainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alma)
            .setContentTitle("拾忆·守常·家长端")
            .setContentText("正在守护家人的紧急提醒")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFY_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    private fun signalLabel(signal: String): String = when (signal) {
        "fall", "sos", "inactive_long", "abnormal_schedule", "holiday", "emotion_fluctuation" -> signal
        else -> "other"
    }

    companion object {
        private const val TAG = "family.service"
        private const val CHANNEL_ID = "alma_family_service"
        private const val CHANNEL_NAME = "家人提醒守护中"
        private const val NOTIFY_ID = 2201
        private const val ACTION_STOP = "com.alma.action.STOP_FAMILY_ALERT"

        /** 进程内服务存活标记（不做持久化）。 */
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            try {
                context.startForegroundService(
                    Intent(context, FamilyAlertService::class.java)
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "family.service start denied: ${e.javaClass.simpleName}", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "family.service start not allowed: ${e.javaClass.simpleName}", e)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, FamilyAlertService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "family.service stop failed: ${e.javaClass.simpleName}", e)
            }
        }

        /** 绑定/解绑后刷新：有绑定则启动/保持，无绑定则停止。 */
        fun refresh(context: Context) {
            if (FamilyPrefs(context).hasBinding) start(context) else stop(context)
        }

        /** 冷启动/回前台兜底自愈：启动条件满足且未运行则启动。 */
        fun ensureRunning(context: Context) {
            if (isRunning) return
            val tokenStore = TokenStore(context)
            if (tokenStore.getToken().isNullOrBlank()) return
            if (tokenStore.getRole() != "family") return
            if (!FamilyPrefs(context).hasBinding) return
            start(context)
        }
    }
}