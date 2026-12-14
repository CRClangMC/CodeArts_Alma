package com.alma.util

import com.alma.data.model.ErrorBody
import com.google.gson.Gson
import java.io.IOException
import java.util.logging.Logger
import retrofit2.HttpException

/**
 * 统一解析后端 `{code, message, trace_id}` 错误体 → 温和中文文案（design §4.1.5-A）。
 *
 * 纯 Kotlin（仅依赖 Gson / retrofit2.HttpException），便于纯 JVM 单测；
 * 日志只记 kind / httpCode / code，不记 message 原文、响应体全文、令牌或口令。
 */
object ApiErrorParser {
    enum class Kind {
        AUTH_INVALID,
        TOKEN_EXPIRED,
        ROLE_NOT_ALLOWED,
        BUSINESS,
        FORBIDDEN,
        NETWORK,
        SERVER,
        UNKNOWN
    }

    data class ParsedApiError(
        val httpCode: Int?,
        val code: String?,
        val message: String?,
        val kind: Kind
    )

    const val AUTH_INVALID_MESSAGE = "账号或密码不正确，请再核对一下"
    const val ROLE_NOT_ALLOWED_MESSAGE = "这个账号是老人账号，请用老人端登录；家长账号请联系家人开通"
    const val FAMILY_NOT_BOUND_MESSAGE = "还没有绑定这位家人"
    const val SERVER_MESSAGE = "系统开了个小差，请稍后再试"

    private val gson = Gson()
    private val logger = Logger.getLogger("alma.api.error")

    /** OkHttp 响应体只能读取一次；按异常实例缓存解析结果，保证重复映射幂等。 */
    private val cache = java.util.WeakHashMap<Throwable, ParsedApiError>()

    fun parse(t: Throwable?): ParsedApiError {
        if (t == null) {
            return ParsedApiError(null, null, null, Kind.UNKNOWN)
        }
        synchronized(cache) { cache[t]?.let { return it } }
        val parsed = parseUncached(t)
        synchronized(cache) { cache[t] = parsed }
        return parsed
    }

    private fun parseUncached(t: Throwable): ParsedApiError {
        if (t is IOException) {
            return ParsedApiError(null, null, null, Kind.NETWORK)
        }
        if (t !is HttpException) {
            return ParsedApiError(null, null, null, Kind.UNKNOWN)
        }
        val httpCode = t.code()
        val body = parseErrorBody(t)
        val code = body?.code
        val message = body?.message
        val kind = when {
            httpCode == 401 && code == "AUTH_INVALID" -> Kind.AUTH_INVALID
            httpCode == 401 -> Kind.TOKEN_EXPIRED
            httpCode == 403 && code == "ROLE_NOT_ALLOWED" -> Kind.ROLE_NOT_ALLOWED
            httpCode == 403 && code == "FAMILY_NOT_BOUND" -> Kind.BUSINESS
            httpCode >= 500 -> Kind.SERVER
            !code.isNullOrBlank() && !message.isNullOrBlank() -> Kind.BUSINESS
            httpCode == 403 -> Kind.FORBIDDEN
            else -> Kind.UNKNOWN
        }
        return ParsedApiError(httpCode = httpCode, code = code, message = message, kind = kind)
    }

    fun toMessage(t: Throwable?): String {
        val parsed = parse(t)
        logger.info(
            "api.error kind=${parsed.kind} httpCode=${parsed.httpCode} code=${parsed.code}"
        )
        if (parsed.httpCode == 403 && parsed.code == "FAMILY_NOT_BOUND") {
            return FAMILY_NOT_BOUND_MESSAGE
        }
        return when (parsed.kind) {
            Kind.AUTH_INVALID -> AUTH_INVALID_MESSAGE
            Kind.TOKEN_EXPIRED -> ErrorMapper.LOGIN_EXPIRED
            Kind.ROLE_NOT_ALLOWED -> ROLE_NOT_ALLOWED_MESSAGE
            Kind.NETWORK -> ErrorMapper.NETWORK
            Kind.SERVER -> SERVER_MESSAGE
            Kind.BUSINESS -> parsed.message?.takeIf { it.isNotBlank() } ?: ErrorMapper.GENERIC
            Kind.FORBIDDEN -> ErrorMapper.FORBIDDEN
            Kind.UNKNOWN -> ErrorMapper.GENERIC
        }
    }

    private fun parseErrorBody(t: HttpException): ErrorBody? {
        return try {
            val raw = t.response()?.errorBody()?.string()
            if (raw.isNullOrBlank()) null else gson.fromJson(raw, ErrorBody::class.java)
        } catch (e: Exception) {
            // 响应体缺失/非法 JSON 时降级为按 HTTP 状态码映射，不抛异常、不打印响应体
            logger.fine("api.error body parse failed: ${e.javaClass.simpleName}")
            null
        }
    }
}