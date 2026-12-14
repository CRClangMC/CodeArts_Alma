package com.alma.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.alma.system.FamilyAlertService
import com.alma.ui.theme.AlmaWarmTheme

/** 家长端独立入口（R10）：承载 [FamilyRootScreen]，回前台时兜底恢复告警服务。 */
class FamilyMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FamilyAlertService.ensureRunning(this)
        setContent {
            AlmaWarmTheme {
                FamilyRootScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        FamilyAlertService.ensureRunning(this)
    }
}