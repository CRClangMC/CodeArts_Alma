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
import com.alma.data.remote.ApiClient
import com.alma.data.repository.EventRepository
import com.alma.ui.MainActivity
import com.alma.util.TokenStore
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
 * 守常前台服务（spec 5.13-1 / DFX 4.2-5）：常驻通知保活，持有传感器守护与心跳定时。
 *
 * - 前台服务类型 `specialUse`（API 34）以满足「后台持续守护」用途声明；
 * - `START_STICKY` + `onTaskRemoved` 自恢复，被系统回收后重建；
 * - 心跳每 `≤1h` 执行：上报 `last_interaction_at` → 后端 `status` 校准 → 本地 24h 兜底判定；
 * - 上报失败落 [PendingEventQueue]，重连后补发；
 * - 第五轮：传感器/心跳只在老人端开启守常时启动；家属端只建 WS 告警通道，避免把家属手机当老人监测。
 */
class ForegroundGuardService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repo: EventRepository
    private lateinit var prefs: GuardPrefs
    private lateinit var guard: GuardController
    private lateinit var fallGuard: FallGuardCoordinator
    private var heartbeatJob: Job? = null
    private var familyAlertClient: FamilyAlertClient? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        repo = EventRepository(ApiClient.create(TokenStore(this)))
        prefs = GuardPrefs(this)
        guard = GuardController(this, scope)
        fallGuard = FallGuardCoordinator(
            context = this,
            eventRepository = repo,
            onSensorEmergency = { guard.triggerSensor() }
        )
        startAsForeground()
        if (prefs.guardEnabled) {
            guard.setGuardEnabled(true)
            fallGuard.startWatch()
            heartbeatJob = scope.launch { heartbeatLoop() }
            scope.launch { guard.flushPending() }
        }
        // 家属端告警通道：仅当当前账号已绑定老人时建立，避免老人账号无效连接
        refreshFamilyChannel()
    }

    /** 按当前绑定状态建立/关闭家属 WS 通道；绑定或解绑后调用。 */
    private fun refreshFamilyChannel() {
        familyAlertClient?.close()
        familyAlertClient = null
        if (!FamilyPrefs(this).hasBinding) return
        val notifier = FamilyAlertNotifier(this, MainActivity::class.java)
        familyAlertClient = FamilyAlertClient(this).also { client ->
            client.connect(onAlert = { alert -> notifier.notify(alert) })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_FAMILY) {
            startAsForeground()
            refreshFamilyChannel()
            return START_STICKY
        }
        startAsForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 任务栈被划掉后自恢复。
     *
     * 根因修复：Android 8+ 在后台调用 `startService` 必然失败，改为
     * [GuardRestartReceiver] 排程一次 `setAndAllowWhileIdle` 广播重启，绕过后台启动限制。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (::prefs.isInitialized && shouldKeepAlive()) {
            GuardRestartReceiver.schedule(applicationContext)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        familyAlertClient?.close()
        familyAlertClient = null
        fallGuard.release()
        guard.setGuardEnabled(false)
        isRunning = false
        scope.cancel()
        // 被系统回收（非用户主动关闭）时排程自愈；主动关闭时 guardEnabled 已为 false
        if (::prefs.isInitialized && shouldKeepAlive()) {
            GuardRestartReceiver.schedule(applicationContext)
        }
        super.onDestroy()
    }

    /** 老人端开了守常，或家属端已绑定老人，服务都需要常驻。 */
    private fun shouldKeepAlive(): Boolean =
        prefs.guardEnabled || FamilyPrefs(this).hasBinding

    private suspend fun heartbeatLoop() {
        while (true) {
            try {
                runHeartbeatOnce()
            } catch (e: Exception) {
                Log.w(TAG, "heartbeat round failed", e)
            }
            delay(GuardTriggerEvaluator.HEARTBEAT_INTERVAL_MS)
        }
    }

    private suspend fun runHeartbeatOnce() {
        val last = prefs.lastInteractionAt
        val now = System.currentTimeMillis()
        if (last <= 0L) {
            // 首次启动以当前时间为基线，避免刚开启即误报 24h 超时
            prefs.markInteraction(now)
            return
        }
        try {
            repo.reportHeartbeat(lastInteractionAt = iso(last), deviceId = null)
            val status = repo.heartbeatStatus()
            val hours = status?.hoursSince ?: ((now - last) / 3_600_000.0)
            val needAlert = status?.needAlert == true ||
                GuardTriggerEvaluator.isHeartbeatTimeout(last, now)
            if (needAlert) guard.triggerHeartbeat(hours)
            guard.flushPending()
        } catch (e: Exception) {
            // 离线：本地按 24h 兜底判定，并把心跳落队列等待补发（spec 5.13.3-2）
            Log.w(TAG, "heartbeat report failed, fallback to local rule", e)
            if (GuardTriggerEvaluator.isHeartbeatTimeout(last, now)) {
                guard.triggerHeartbeat((now - last) / 3_600_000.0)
            }
            guard.enqueueHeartbeatForRetry(iso(last))
        }
    }

    private fun startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW)
            )
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alma)
            .setContentTitle("拾忆·守常 正在守护您")
            .setContentText("摔倒、长时间没说话等异常会及时提醒家人")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFY_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    private fun iso(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(millis))

    companion object {
        private const val TAG = "guard.service"
        private const val CHANNEL_ID = "alma_guard_service"
        private const val CHANNEL_NAME = "守常守护"
        private const val NOTIFY_ID = 1101
        private const val ACTION_STOP = "com.alma.action.STOP_GUARD"
        private const val ACTION_REFRESH_FAMILY = "com.alma.action.REFRESH_FAMILY_CHANNEL"

        /** 进程内服务存活标记：供权限页在回到前台时补启动（被系统回收后自愈）。 */
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, ForegroundGuardService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            GuardRestartReceiver.cancel(context)
            context.stopService(Intent(context, ForegroundGuardService::class.java))
        }

        /** 绑定/解绑后刷新家属通道：服务在跑就下发 action，否则按需启动。 */
        fun refreshFamilyChannel(context: Context) {
            val serviceIntent = Intent(context, ForegroundGuardService::class.java)
                .setAction(ACTION_REFRESH_FAMILY)
            if (isRunning) {
                context.startService(serviceIntent)
            } else if (FamilyPrefs(context).hasBinding || GuardPrefs(context).guardEnabled) {
                start(context)
            }
        }
    }
}