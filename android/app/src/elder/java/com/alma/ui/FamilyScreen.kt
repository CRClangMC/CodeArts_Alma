package com.alma.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.alma.system.FamilyPrefs
import com.alma.system.ForegroundGuardService

/**
 * 老人端「家人关怀」入口（薄包装）：保留返回按钮与既有行为，
 * 业务主体复用共享层 [FamilyContent]，避免老人端与家长端逻辑分叉。
 */
@Composable
fun FamilyScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val familyPrefs = remember { FamilyPrefs(context) }
    FamilyContent(
        onBack = onBack,
        onBindingChanged = { familyPrefs.hasBinding = it },
        onChannelRefresh = { ForegroundGuardService.refreshFamilyChannel(context) }
    )
}