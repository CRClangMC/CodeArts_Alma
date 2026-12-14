package com.alma.system

import android.content.Context

/** 守常本地状态：守护开关、最近交互时间、同类触发冷却（spec 5.13-5/8）。 */
class GuardPrefs(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var guardEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var lastInteractionAt: Long
        get() = prefs.getLong(KEY_LAST_INTERACTION, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_INTERACTION, value).apply()

    fun markInteraction(now: Long = System.currentTimeMillis()) {
        lastInteractionAt = now
    }

    fun inCooldown(type: String, now: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong(cooldownKey(type), 0L)
        return last > 0L && now - last < GuardTriggerEvaluator.COOLDOWN_MILLIS
    }

    fun markTriggered(type: String, now: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(cooldownKey(type), now).apply()
    }

    private fun cooldownKey(type: String): String = "$KEY_COOLDOWN_PREFIX$type"

    companion object {
        private const val PREFS_NAME = "alma_guard"
        private const val KEY_ENABLED = "guard_enabled"
        private const val KEY_LAST_INTERACTION = "last_interaction_at"
        private const val KEY_COOLDOWN_PREFIX = "cooldown_"
    }
}