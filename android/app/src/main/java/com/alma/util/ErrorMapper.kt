package com.alma.util

/** 技术错误 → 适老温和口语（技术细节只写日志，绝不直显给老人，spec 5.7-5/6）。 */
object ErrorMapper {
    const val LOGIN_EXPIRED = "登录过期了，请重新登录一下"
    const val FORBIDDEN = "这项内容暂时看不了"
    const val NETWORK = "网络不太顺，请稍后再试或让家人帮忙看看"
    const val GENERIC = "知叙有点走神，稍等我们再聊"

    /** 保留既有常量与签名，统一委托 [ApiErrorParser]（老人端调用点零改动）。 */
    fun message(t: Throwable?): String = ApiErrorParser.toMessage(t)
}