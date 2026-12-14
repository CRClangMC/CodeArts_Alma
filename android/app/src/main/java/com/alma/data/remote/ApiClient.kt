package com.alma.data.remote

import com.alma.BuildConfig
import com.alma.util.SessionExpiryBus
import com.alma.util.TokenStore
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/** Retrofit 客户端工厂：统一超时与鉴权链（P0 规则 6）。 */
object ApiClient {
    // 后端地址由构建参数 -Palma.baseUrl 注入（见 app/build.gradle），不写死在代码里
    var baseUrl: String = BuildConfig.BASE_URL

    /**
     * 统一装配 401 会话过期处理：清除本地会话 + 通知 [SessionExpiryBus]；
     * 可选 [onSessionExpired] 作为附加回调（在统一清理之后执行）。
     */
    fun create(
        tokenStore: TokenStore,
        onSessionExpired: (() -> Unit)? = null
    ): AlmaApiService {
        val handleExpired: () -> Unit = {
            tokenStore.clear()
            SessionExpiryBus.notifyExpired()
            onSessionExpired?.invoke()
        }
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC // 禁 BODY，防令牌入日志
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor { tokenStore.getToken() })
            .authenticator(TokenRefreshInterceptor(handleExpired))
            .addInterceptor(logging)
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AlmaApiService::class.java)
    }
}