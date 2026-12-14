package com.alma.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 守常服务自愈接收器：开机 / 应用升级 / 服务被划掉或杀死后的延迟重启。
 *
 * 只在用户已开启「守常守护」（[GuardPrefs.guardEnabled]）时拉起；
 * Android 12+ 后台启动前台服务受限时只记日志，等用户下次回到应用自愈，不崩溃。
 */
class GuardRestartReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != ACTION_RESTART
        ) {
            return
        }
        if (!GuardPrefs(context).guardEnabled) {
            Log.i(TAG, "guard disabled, skip $action")
            return
        }
        try {
            ForegroundGuardService.start(context)
        } catch (e: Exception) {
            Log.w(TAG, "restart guard service failed after $action", e)
        }
    }

    companion object {
        private const val TAG = "guard.restart"
        private const val ACTION_RESTART = "com.alma.action.RESTART_GUARD"
        private const val REQUEST_CODE = 2201
        private const val RESTART_DELAY_MS = 1_000L

        /** 排程一次延迟重启（`setAndAllowWhileIdle`，不依赖精确闹钟权限）。 */
        fun schedule(context: Context, delayMs: Long = RESTART_DELAY_MS) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delayMs,
                pendingRestart(context)
            )
        }

        fun cancel(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.cancel(pendingRestart(context))
        }

        private fun pendingRestart(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                Intent(context, GuardRestartReceiver::class.java).setAction(ACTION_RESTART),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}