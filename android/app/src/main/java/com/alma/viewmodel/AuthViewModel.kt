package com.alma.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alma.data.model.LoginRequest
import com.alma.data.remote.ApiClient
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 登录与令牌管理。 */
class AuthViewModel(app: Application) : AndroidViewModel(app) {
    private val tokenStore = TokenStore(app)
    private val api = ApiClient.create(tokenStore)

    fun login(username: String, password: String, onDone: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                val token = api.login(LoginRequest(username, password)).data?.accessToken
                if (token.isNullOrBlank()) {
                    onDone(false, "登录失败")
                } else {
                    tokenStore.saveToken(token)
                    onDone(true, null)
                }
            } catch (e: Exception) {
                onDone(false, e.message ?: "登录失败")
            }
        }
    }
}