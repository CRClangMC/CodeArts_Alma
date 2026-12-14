package com.alma.system

import android.content.Context
import android.util.Log
import com.alma.data.remote.ApiClient
import com.alma.util.TokenStore
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 家属端收到的一条告警。 */
data class FamilyAlert(
    val signal: String,
    val message: String,
    val priority: String = "high"
)

/**
 * 家属端告警通道（第四轮 / 第十轮增强）：通过 WebSocket 接收老人端摔倒/危急/守常信号。
 *
 * - 鉴权走 query token（WS 无法自定义头），日志严禁打印 URL/token 与告警正文；
 * - 后端返回 `no_binding` 时触发 [onNoBinding] 并停止重连；
 * - 非主动关闭的 `onFailure`/`onClosed` 触发 [onDisconnected]，供前台服务按退避调度重连；
 * - 修复 `stopped` 标志导致 `close()` 后永久无法再 `connect()` 的缺陷（P0 规则 3）。
 */
class FamilyAlertClient(context: Context) {

    private val appContext = context.applicationContext
    private val tokenStore = TokenStore(appContext)
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    /** 仅表示本次连接由本端主动关闭（close/no_binding），用于抑制回调与日志噪声。 */
    @Volatile
    private var closedByClient = false

    /**
     * 建立连接；已有连接或缺少令牌时忽略。
     *
     * [onDisconnected] 在非主动关闭的失败/关闭时回调；[onNoBinding] 在后端返回无绑定时回调。
     */
    fun connect(
        onAlert: (FamilyAlert) -> Unit,
        onDisconnected: (() -> Unit)? = null,
        onNoBinding: (() -> Unit)? = null
    ) {
        val token = tokenStore.getToken()
        if (token.isNullOrBlank() || webSocket != null) return
        closedByClient = false
        val base = ApiClient.baseUrl.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val encoded = URLEncoder.encode(token, "UTF-8")
        val request = Request.Builder()
            .url("$base/api/v1/ws/family?token=$encoded")
            .build()
        Log.i(TAG, "ws state=connect")
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val alert = parseAlert(text, onNoBinding)
                if (alert != null) onAlert(alert)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (this@FamilyAlertClient.webSocket === webSocket) {
                    this@FamilyAlertClient.webSocket = null
                }
                Log.w(TAG, "ws state=failure reason=${t.javaClass.simpleName}")
                if (!closedByClient) onDisconnected?.invoke()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (this@FamilyAlertClient.webSocket === webSocket) {
                    this@FamilyAlertClient.webSocket = null
                }
                Log.i(TAG, "ws state=closed code=$code")
                if (!closedByClient) onDisconnected?.invoke()
            }
        })
    }

    /** 主动关闭（退出登录/停止服务）；之后仍可再次 [connect]。 */
    fun close() {
        closedByClient = true
        val socket = webSocket
        webSocket = null
        socket?.close(1000, null)
        Log.i(TAG, "ws state=closed by_client")
    }

    private fun parseAlert(text: String, onNoBinding: (() -> Unit)?): FamilyAlert? = try {
        val obj = JsonParser.parseString(text).asJsonObject
        val type = obj.get("type")?.asString
        if (type == "no_binding") {
            Log.i(TAG, "ws state=no_binding")
            closedByClient = true
            val socket = webSocket
            webSocket = null
            socket?.close(1000, null)
            onNoBinding?.invoke()
            null
        } else if (type == "alert") {
            val alert = FamilyAlert(
                signal = obj.get("signal")?.asString ?: "异常",
                message = obj.get("message")?.asString ?: "家里老人可能需要关心",
                priority = obj.get("priority")?.asString ?: "high"
            )
            Log.i(TAG, "ws state=alert signal=${signalLabel(alert.signal)}")
            alert
        } else {
            null
        }
    } catch (e: Exception) {
        // 不打印消息正文，只记异常类型
        Log.w(TAG, "ws parse failed: ${e.javaClass.simpleName}")
        null
    }

    /** 仅记录白名单内的信号类型，避免把任意文本带入日志。 */
    private fun signalLabel(signal: String): String = when (signal) {
        "fall", "sos", "inactive_long", "abnormal_schedule", "holiday", "emotion_fluctuation" -> signal
        else -> "other"
    }

    companion object {
        private const val TAG = "family.ws"
    }
}