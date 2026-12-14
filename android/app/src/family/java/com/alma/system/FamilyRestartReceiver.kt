package com.alma.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.alma.util.TokenStore

/**
 * 家长端开机/更新后恢复告警通道（R10-T5，design §4.1.6）。
 *
 * 仅当已登录家长账号且已绑定老人时尝试拉起 [FamilyAlertService]；
 * Android 12+ 后台启动前台服务可能受限（`ForegroundServiceStartNotAllowedException` 为
 * `IllegalStateException` 子类），捕获后记 `family.service` 日志不崩溃，
 * 待用户打开应用时由 `FamilyMainActivity.ensureRunning` 兜底恢复。
 */
class FamilyRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val tokenStore = TokenStore(context)
        if (tokenStore.getToken().isNullOrBlank()) return
        if (tokenStore.getRole() != "family") return
        if (!FamilyPrefs(context).hasBinding) return
        try {
            Log.i(LOG_TAG, "family.service restart action=$action")
            FamilyAlertService.ensureRunning(context)
        } catch (e: SecurityException) {
            Log.w(LOG_TAG, "family.service restart denied: ${e.javaClass.simpleName}", e)
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "family.service restart not allowed: ${e.javaClass.simpleName}", e)
        }
    }

    private companion object {
        const val LOG_TAG = "family.service"
    }
}