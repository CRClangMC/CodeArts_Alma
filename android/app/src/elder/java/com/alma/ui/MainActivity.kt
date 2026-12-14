package com.alma.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.alma.system.FamilyPrefs
import com.alma.system.ForegroundGuardService
import com.alma.system.GuardPrefs
import com.alma.ui.theme.AlmaWarmTheme

/** Compose 主入口（承载 RootScreen）。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 冷启动自愈：老人端开了守常或家属端已绑定老人时，服务被系统回收后补启动
        val needGuard = GuardPrefs(this).guardEnabled || FamilyPrefs(this).hasBinding
        if (needGuard && !ForegroundGuardService.isRunning) {
            ForegroundGuardService.start(this)
        }
        setContent {
            AlmaWarmTheme {
                RootScreen()
            }
        }
    }
}