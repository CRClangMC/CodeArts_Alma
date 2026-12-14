package com.alma.ui

import android.app.Activity
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.alma.data.remote.ApiClient
import com.alma.system.FamilyPrefs
import com.alma.system.ForegroundGuardService
import com.alma.util.ErrorMapper
import com.alma.util.SessionExpiryBus
import com.alma.util.TokenStore

/** 应用内路由（第四轮）：显式返回栈，首页按返回退到后台而不是销毁进程。 */
private sealed interface AlmaRoute {
    data object Home : AlmaRoute
    data object Chat : AlmaRoute
    data object Permissions : AlmaRoute
    data object Memo : AlmaRoute
    data object Family : AlmaRoute
}

/**
 * 启动分流 + 返回栈。
 *
 * 返回键规则（根因修复）：
 * - 栈深 > 1：弹栈（聊天/权限 → 首页），不退出应用；
 * - 栈深 = 1（首页或登录页）：`moveTaskToBack(true)`，等价 Home 键，Activity 不销毁、前台服务与 TTS 不中断。
 *
 * [BackHandler] 底层即 `OnBackPressedDispatcher`，统一在此接管，避免各页面自行 `finish()`。
 */
@Composable
fun RootScreen() {
    val context = LocalContext.current
    val activity = context as? Activity
    val tokenStore = remember { TokenStore(context) }
    var loggedIn by remember { mutableStateOf(!tokenStore.getToken().isNullOrBlank()) }
    var expiryError by remember { mutableStateOf<String?>(null) }
    val stack = remember { mutableStateListOf<AlmaRoute>(AlmaRoute.Home) }

    // 会话过期统一入口（401 自愈）：清会话回登录页并展示温和提示，不自动重放请求
    LaunchedEffect(Unit) {
        SessionExpiryBus.expired.collect {
            tokenStore.clear()
            stack.clear()
            stack.add(AlmaRoute.Home)
            expiryError = ErrorMapper.LOGIN_EXPIRED
            loggedIn = false
        }
    }

    BackHandler(enabled = true) {
        when {
            !loggedIn -> activity?.moveTaskToBack(true)
            stack.size > 1 -> stack.removeAt(stack.lastIndex)
            else -> activity?.moveTaskToBack(true)
        }
    }

    // 登录后识别角色（第五轮）：已绑定老人即为家属端，需要建立告警通道
    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        try {
            val items = ApiClient.create(tokenStore).listElders().data?.items.orEmpty()
            FamilyPrefs(context).hasBinding = items.isNotEmpty()
            if (items.isNotEmpty()) {
                ForegroundGuardService.refreshFamilyChannel(context)
            }
        } catch (e: Exception) {
            Log.w("alma.role", "role probe failed: ${e.javaClass.simpleName}")
        }
    }

    if (!loggedIn) {
        LoginScreen(
            initialError = expiryError,
            onLoggedIn = {
                expiryError = null
                stack.clear()
                stack.add(AlmaRoute.Home)
                loggedIn = true
            }
        )
        return
    }

    when (stack.last()) {
        AlmaRoute.Home -> HomeScreen(
            onOpenChat = { stack.add(AlmaRoute.Chat) },
            onOpenFamily = { stack.add(AlmaRoute.Family) },
            onOpenPermissions = { stack.add(AlmaRoute.Permissions) },
            onLogout = {
                tokenStore.clear()
                stack.clear()
                stack.add(AlmaRoute.Home)
                loggedIn = false
            },
        )

        AlmaRoute.Chat -> ChatScreen(
            onBack = { stack.removeAt(stack.lastIndex) },
            onOpenMemo = { stack.add(AlmaRoute.Memo) },
        )

        AlmaRoute.Permissions -> PermissionGuideScreen(onBack = { stack.removeAt(stack.lastIndex) })
        AlmaRoute.Memo -> MemoListScreen(onBack = { stack.removeAt(stack.lastIndex) })
        AlmaRoute.Family -> FamilyScreen(onBack = { stack.removeAt(stack.lastIndex) })
    }
}