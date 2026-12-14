package com.alma.system

import android.content.Context

/**
 * 家属角色本地标记（第五轮）。
 *
 * 只存一个布尔值：当前登录账号是否已绑定至少一位老人。
 * 守常前台服务据此决定是否建立家属 WS 通道，避免老人账号每次连上又收到 `no_binding`。
 */
class FamilyPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("alma_family_prefs", Context.MODE_PRIVATE)

    var hasBinding: Boolean
        get() = prefs.getBoolean(KEY_HAS_BINDING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HAS_BINDING, value).apply()
        }

    /** 退出登录/会话过期时重置绑定标记，避免换账号残留。 */
    fun clear() {
        prefs.edit().remove(KEY_HAS_BINDING).apply()
    }

    private companion object {
        const val KEY_HAS_BINDING = "has_binding"
    }
}