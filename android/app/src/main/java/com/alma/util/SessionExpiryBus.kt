package com.alma.util

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 会话过期事件总线：由 `ApiClient` 装配的 401 处理器唯一触发（design §4.2.4）。
 *
 * 事件无载荷（不携带令牌或用户信息）；`tryEmit` 线程安全，可从 OkHttp 回调线程调用；
 * UI 侧在 `LaunchedEffect` 中 `collect` 后自行清理会话并回到登录页。
 */
object SessionExpiryBus {
    private val _expired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val expired: SharedFlow<Unit> = _expired.asSharedFlow()

    fun notifyExpired() {
        _expired.tryEmit(Unit)
    }
}