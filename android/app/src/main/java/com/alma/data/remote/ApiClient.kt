package com.alma.data.remote

import com.alma.util.TokenStore
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/** Retrofit 客户端工厂：统一超时与鉴权头（P0 规则 6）。 */
object ApiClient {
    // Android 模拟器访问宿主机用 10.0.2.2；真机请改为后端所在可访问地址
    var baseUrl: String = "http://10.0.2.2:8000/"

    fun create(tokenStore: TokenStore): AlmaApiService {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor { tokenStore.getToken() })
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