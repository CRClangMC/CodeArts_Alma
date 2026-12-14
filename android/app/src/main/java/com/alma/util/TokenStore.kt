package com.alma.util

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** 令牌加密存储（EncryptedSharedPreferences），不落明文日志（P0 规则 8）。 */
class TokenStore(context: Context) {

    private val prefs = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "alma_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveToken(token: String) {
        prefs.edit().putString(KEY_TOKEN, token).apply()
    }

    fun getToken(): String? = prefs.getString(KEY_TOKEN, null)

    /** 保存一次登录会话（令牌 + 用户名 + 时间 + 角色），全部加密存储。 */
    fun saveSession(
        token: String,
        username: String,
        savedAtMillis: Long,
        role: String? = null
    ) {
        val editor = prefs.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USERNAME, username)
            .putLong(KEY_SAVED_AT, savedAtMillis)
        if (role != null) {
            editor.putString(KEY_ROLE, role)
        } else {
            editor.remove(KEY_ROLE) // 旧调用不带角色：避免残留上一次登录的角色
        }
        editor.apply()
    }

    fun getUsername(): String? = prefs.getString(KEY_USERNAME, null)

    fun getRole(): String? = prefs.getString(KEY_ROLE, null)

    /** 本地粗判：无记录或超过 maxAge 视为需重新校验（仅用于启动分流）。 */
    fun isExpiredGrace(maxAgeMillis: Long): Boolean {
        val savedAt = prefs.getLong(KEY_SAVED_AT, 0L)
        return savedAt == 0L || (System.currentTimeMillis() - savedAt > maxAgeMillis)
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_TOKEN = "jwt_token"
        private const val KEY_USERNAME = "username"
        private const val KEY_SAVED_AT = "saved_at"
        private const val KEY_ROLE = "role"
    }
}