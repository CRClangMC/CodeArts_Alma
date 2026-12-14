package com.alma.ui

import android.app.Activity
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.alma.data.remote.ApiClient
import com.alma.system.FamilyAlertService
import com.alma.system.FamilyPrefs
import com.alma.util.ApiErrorParser
import com.alma.util.ErrorMapper
import com.alma.util.FamilyRoleResolver
import com.alma.util.SessionExpiryBus
import com.alma.util.TokenStore

private enum class FamilyStage { Checking, Login, Home }

/**
 * 家长端根页面：登录态/角色分流 + 会话过期统一处理 + 返回键退后台（design §4.1.4）。
 *
 * - 有 token 且 role=family → 直接进首页（离线可用），后台 `/auth/me` 复核；
 * - 有 token 无 role（旧版升级）→ 「正在确认身份…」调 `/auth/me`，仅 family 才落盘进入；
 * - 无 token → 登录页；
 * - 返回键统一 `moveTaskToBack(true)`，不销毁进程以保持告警服务存活。
 */
@Composable
fun FamilyRootScreen() {
    val context = LocalContext.current
    val activity = context as? Activity
    val tokenStore = remember { TokenStore(context) }
    val prefs = remember { FamilyPrefs(context) }
    val api = remember { ApiClient.create(tokenStore) }

    val initialStage = remember {
        val token = tokenStore.getToken()
        when {
            token.isNullOrBlank() -> FamilyStage.Login
            tokenStore.getRole() == "family" -> FamilyStage.Home
            tokenStore.getRole().isNullOrBlank() -> FamilyStage.Checking
            else -> {
                tokenStore.clear()
                FamilyStage.Login
            }
        }
    }
    var stage by remember { mutableStateOf(initialStage) }
    var loginNotice by remember { mutableStateOf<String?>(null) }

    // 401 会话过期统一入口：清会话、清绑定标记、停服务并回登录页
    LaunchedEffect(Unit) {
        SessionExpiryBus.expired.collect {
            tokenStore.clear()
            prefs.clear()
            FamilyAlertService.stop(context)
            Log.i(LOG_TAG, "family.role result=UNDETERMINED target=login")
            loginNotice = ErrorMapper.LOGIN_EXPIRED
            stage = FamilyStage.Login
        }
    }

    // 有 token 无 role：调 /auth/me 判定角色，非 family 不保存会话
    LaunchedEffect(stage) {
        if (stage != FamilyStage.Checking) return@LaunchedEffect
        val token = tokenStore.getToken()
        try {
            val role = api.getMe().data?.role
            when (FamilyRoleResolver.resolve(role)) {
                FamilyRoleResolver.Role.FAMILY -> {
                    if (!token.isNullOrBlank()) {
                        tokenStore.saveSession(
                            token = token,
                            username = tokenStore.getUsername().orEmpty(),
                            savedAtMillis = System.currentTimeMillis(),
                            role = "family"
                        )
                    }
                    Log.i(LOG_TAG, "family.role result=FAMILY target=family_home")
                    stage = FamilyStage.Home
                }

                FamilyRoleResolver.Role.NON_FAMILY -> {
                    tokenStore.clear()
                    prefs.clear()
                    FamilyAlertService.stop(context)
                    Log.i(LOG_TAG, "family.role result=NON_FAMILY target=login")
                    loginNotice = ApiErrorParser.ROLE_NOT_ALLOWED_MESSAGE
                    stage = FamilyStage.Login
                }

                FamilyRoleResolver.Role.UNDETERMINED -> {
                    tokenStore.clear()
                    prefs.clear()
                    FamilyAlertService.stop(context)
                    Log.i(LOG_TAG, "family.role result=UNDETERMINED target=login")
                    loginNotice = FAMILY_UNDETERMINED_MESSAGE
                    stage = FamilyStage.Login
                }
            }
        } catch (e: Exception) {
            val kind = ApiErrorParser.parse(e).kind
            tokenStore.clear()
            prefs.clear()
            FamilyAlertService.stop(context)
            Log.w(LOG_TAG, "family.role result=UNDETERMINED target=login kind=$kind")
            loginNotice = ApiErrorParser.toMessage(e)
            stage = FamilyStage.Login
        }
    }

    // 已进入首页后的后台角色复核（离线失败不影响当前使用）
    LaunchedEffect(stage) {
        if (stage != FamilyStage.Home) return@LaunchedEffect
        try {
            val role = api.getMe().data?.role
            if (role != null && FamilyRoleResolver.resolve(role) != FamilyRoleResolver.Role.FAMILY) {
                tokenStore.clear()
                prefs.clear()
                FamilyAlertService.stop(context)
                Log.i(LOG_TAG, "family.role result=NON_FAMILY target=login")
                loginNotice = ApiErrorParser.ROLE_NOT_ALLOWED_MESSAGE
                stage = FamilyStage.Login
            } else {
                Log.i(LOG_TAG, "family.role result=FAMILY target=family_home")
            }
        } catch (e: Exception) {
            // 401 由 SessionExpiryBus 统一处理；网络异常保留离线登录态
            Log.w(LOG_TAG, "family.role result=UNDETERMINED target=family_home kind=${ApiErrorParser.parse(e).kind}")
        }
    }

    BackHandler(enabled = true) {
        activity?.moveTaskToBack(true)
    }

    when (stage) {
        FamilyStage.Checking -> Box(
            modifier = Modifier.fillMaxSize().background(com.alma.ui.theme.WarmBg),
            contentAlignment = Alignment.Center
        ) {
            Text("正在确认身份…", fontSize = 24.sp, color = com.alma.ui.theme.WarmText)
        }

        FamilyStage.Login -> FamilyLoginScreen(
            initialNotice = loginNotice,
            onLoggedIn = {
                loginNotice = null
                stage = FamilyStage.Home
            }
        )

        FamilyStage.Home -> FamilyHomeScreen(
            onLoggedOut = {
                loginNotice = null
                stage = FamilyStage.Login
            }
        )
    }
}

private const val LOG_TAG = "family.role"