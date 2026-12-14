package com.alma.util

/**
 * 家长端告警通道断线重连退避（design §4.2.4）。
 *
 * attempt 从 0 起依次返回 1000, 2000, 4000, 8000, 16000, 30000, 30000…（毫秒）。
 * 负数按 0 处理；超大 attempt 不左移溢出，统一封顶 30s。
 */
object FamilyReconnectBackoff {
    const val MAX_DELAY_MS: Long = 30_000L

    fun nextDelayMs(attempt: Int): Long {
        val safeAttempt = if (attempt < 0) 0 else attempt.coerceAtMost(MAX_EXPONENT)
        val delay = BASE_DELAY_MS shl safeAttempt
        return delay.coerceAtMost(MAX_DELAY_MS)
    }

    private const val BASE_DELAY_MS = 1_000L
    private const val MAX_EXPONENT = 5
}