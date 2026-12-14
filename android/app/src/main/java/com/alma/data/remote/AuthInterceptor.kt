package com.alma.data.remote

import okhttp3.Interceptor
import okhttp3.Response

/** 全量注入登录令牌：除 /auth/login 外所有请求带 Authorization（修复 401 根因之一）。 */
class AuthInterceptor(private val tokenProvider: () -> String?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath
        val token = tokenProvider()
        val authed = if (!path.contains("/auth/login") && !token.isNullOrBlank()) {
            request.newBuilder().addHeader("Authorization", "Bearer $token").build()
        } else {
            request
        }
        return chain.proceed(authed)
    }
}