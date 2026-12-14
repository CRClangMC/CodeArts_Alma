package com.alma.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alma.data.model.LoginRequest
import com.alma.data.model.TokenData
import com.alma.data.remote.ApiClient
import com.alma.util.ApiErrorParser
import com.alma.util.ErrorMapper
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 新登录路径的结果：成功只返回角色，不直接保存会话（由调用方按角色判定后决定）。 */
sealed interface LoginOutcome {
    data class Success(val role: String?) : LoginOutcome
    data class Failure(val message: String) : LoginOutcome
}

/** 登录与令牌管理（在 RootScreen 中被真正调用，消除“AuthViewModel 无调用点”根因）。 */
class AuthViewModel(app: Application) : AndroidViewModel(app) {
    private val tokenStore = TokenStore(app)
    private val api = ApiClient.create(tokenStore)
    private var pendingToken: String? = null

    fun tokenStore(): TokenStore = tokenStore

    /** 取出最近一次成功登录的令牌（仅内存，取后清空）；由调用方决定是否加密保存。 */
    fun consumePendingToken(): String? {
        val token = pendingToken
        pendingToken = null
        return token
    }

    /**
     * 扩展路径：支持 clientType（家长端传 "family"，老人端不传）。
     * 成功返回 role 且不直接保存会话；失败文案统一来自 [ApiErrorParser]。
     */
    fun login(
        username: String,
        password: String,
        clientType: String? = null,
        onDone: (LoginOutcome) -> Unit
    ) {
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val typeLabel = clientType ?: "unspecified"
            try {
                val data = requestLogin(username, password, clientType)
                val token = data?.accessToken
                val elapsed = System.currentTimeMillis() - startedAt
                if (token.isNullOrBlank()) {
                    Log.w(
                        LOG_TAG,
                        "auth.login client_type=$typeLabel result=empty elapsedMs=$elapsed role=unknown"
                    )
                    onDone(LoginOutcome.Failure(ErrorMapper.GENERIC))
                } else {
                    pendingToken = token
                    Log.i(
                        LOG_TAG,
                        "auth.login client_type=$typeLabel result=success elapsedMs=$elapsed " +
                            "role=${roleLabel(data.role)}"
                    )
                    onDone(LoginOutcome.Success(data.role))
                }
            } catch (e: Exception) {
                val parsed = ApiErrorParser.parse(e)
                val elapsed = System.currentTimeMillis() - startedAt
                val role = if (parsed.kind == ApiErrorParser.Kind.ROLE_NOT_ALLOWED) {
                    "elder"
                } else {
                    "unknown"
                }
                Log.w(
                    LOG_TAG,
                    "auth.login client_type=$typeLabel result=${resultLabel(parsed.kind)} " +
                        "elapsedMs=$elapsed role=$role"
                )
                onDone(LoginOutcome.Failure(ApiErrorParser.toMessage(e)))
            }
        }
    }

    /** 旧重载兼容（老人端 LoginScreen）：不传 client_type，成功即保存会话。 */
    fun login(username: String, password: String, onDone: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            try {
                val data = requestLogin(username, password, null)
                val token = data?.accessToken
                val elapsed = System.currentTimeMillis() - startedAt
                if (token.isNullOrBlank()) {
                    Log.w(
                        LOG_TAG,
                        "auth.login client_type=unspecified result=empty elapsedMs=$elapsed role=unknown"
                    )
                    onDone(false, ErrorMapper.GENERIC)
                } else {
                    tokenStore.saveSession(token, username, System.currentTimeMillis())
                    Log.i(
                        LOG_TAG,
                        "auth.login client_type=unspecified result=success elapsedMs=$elapsed " +
                            "role=${roleLabel(data.role)}"
                    )
                    onDone(true, null)
                }
            } catch (e: Exception) {
                val parsed = ApiErrorParser.parse(e)
                val elapsed = System.currentTimeMillis() - startedAt
                Log.w(
                    LOG_TAG,
                    "auth.login client_type=unspecified result=${resultLabel(parsed.kind)} " +
                        "elapsedMs=$elapsed role=unknown"
                )
                onDone(false, ApiErrorParser.toMessage(e))
            }
        }
    }

    private suspend fun requestLogin(
        username: String,
        password: String,
        clientType: String?
    ): TokenData? = api.login(LoginRequest(username, password, clientType)).data

    private fun roleLabel(role: String?): String = when (role) {
        "family" -> "family"
        "elder" -> "elder"
        else -> "unknown"
    }

    private fun resultLabel(kind: ApiErrorParser.Kind): String = when (kind) {
        ApiErrorParser.Kind.AUTH_INVALID -> "invalid"
        ApiErrorParser.Kind.ROLE_NOT_ALLOWED -> "role"
        ApiErrorParser.Kind.NETWORK -> "network"
        ApiErrorParser.Kind.SERVER -> "server"
        else -> "error"
    }

    companion object {
        private const val LOG_TAG = "auth.login"
    }
}