package com.alma.data.remote

import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 401 自愈：同一请求最多处理一次，避免无限重试循环。
 * 因安全不缓存口令，无法静默重登；此处清除失效令牌并通知 UI 回到登录页（spec 5.7-4）。
 */
class TokenRefreshInterceptor(private val onUnauthorized: () -> Unit) : Authenticator {
    private val healing = AtomicBoolean(false)

    override fun authenticate(route: Route?, response: Response): Request? {
        val request = response.request
        // 登录等未带令牌的请求：401 是凭据错误，不是会话过期，不触发会话过期事件
        if (request.header("Authorization").isNullOrBlank()) {
            return null
        }
        // 登录请求绝不触发会话过期（避免误清既有会话）
        if (request.url.encodedPath.contains("/auth/login")) {
            return null
        }
        if (responseCount(response) >= 1) {
            return null // 已重试过一次，放弃，交由 UI 引导登录
        }
        if (healing.compareAndSet(false, true)) {
            try {
                onUnauthorized()
            } finally {
                healing.set(false)
            }
        }
        return null
    }

    private fun responseCount(response: Response): Int {
        var count = 0
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}