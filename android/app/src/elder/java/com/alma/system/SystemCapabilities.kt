package com.alma.system

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.net.Uri

import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import com.alma.data.remote.ApiClient
import com.alma.data.repository.EventRepository
import com.alma.util.TokenStore

/** 系统能力状态自检（权限/服务是否已开启），供权限引导页与业务调用共用。 */
object SystemCapabilities {

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isAccessibilityEnabled(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startSafely(context, intent) {
            Toast.makeText(context, "没打开悬浮窗设置，请到系统设置里授权", Toast.LENGTH_LONG).show()
        }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startSafely(context, intent) {
            Toast.makeText(context, "没打开无障碍设置，请到系统设置里开启", Toast.LENGTH_LONG).show()
        }
    }

    fun openNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startSafely(context, intent) {
            Toast.makeText(context, "没打开通知设置，请到系统设置里开启", Toast.LENGTH_LONG).show()
        }
    }

    /** 供权限页构造事件仓库（与主界面共用同一 ApiClient 配置）。 */
    fun eventRepository(context: Context): EventRepository =
        EventRepository(ApiClient.create(TokenStore(context)))

    fun runtimePermissionsForCall(): Array<String> =
        arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)

    private fun startSafely(context: Context, intent: Intent, onFailure: () -> Unit) {
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            android.util.Log.w("capability", "open settings failed", e)
            onFailure()
        }
    }
}