package com.alma.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alma.system.FamilyAlertNotifier
import com.alma.system.FamilyAlertService
import com.alma.system.FamilyPrefs
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmText
import com.alma.util.TokenStore

/**
 * 家长端首页（R10）：标题 + 通知权限引导条 + 共享 [FamilyContent] + 退出登录。
 *
 * 不展示老人端聊天/语音/备忘/守常入口，也不提供修改老人分享开关的入口。
 */
@Composable
fun FamilyHomeScreen(onLoggedOut: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { FamilyPrefs(context) }
    val tokenStore = remember { TokenStore(context) }
    var notificationsReady by remember { mutableStateOf(notificationsEnabled(context)) }
    var askedOnce by remember { mutableStateOf(false) }

    fun refreshNotificationState() {
        notificationsReady = notificationsEnabled(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) askedOnce = true
        refreshNotificationState()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshNotificationState()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WarmBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Text(
            "拾忆·守常·家长端",
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            color = WarmText,
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp)
        )
        Spacer(Modifier.height(8.dp))

        if (!notificationsReady) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "通知还没有打开，收不到家人的紧急提醒",
                        fontSize = 20.sp,
                        color = WarmText
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            if (needsPermission && !askedOnce) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings(context)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    ) {
                        Text("去开启通知", fontSize = 22.sp)
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            FamilyContent(
                onBack = null,
                onBindingChanged = { has ->
                    prefs.hasBinding = has
                    FamilyAlertService.refresh(context)
                },
                onChannelRefresh = { FamilyAlertService.refresh(context) },
                applySystemBarPadding = false
            )
        }

        OutlinedButton(
            onClick = {
                tokenStore.clear()
                prefs.clear()
                FamilyAlertService.stop(context)
                onLoggedOut()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .heightIn(min = 56.dp)
        ) {
            Text("退出登录", fontSize = 24.sp)
        }
    }
}

private fun notificationsEnabled(context: Context): Boolean {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return false
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager?.getNotificationChannel(FamilyAlertNotifier.CHANNEL_ID)
    // 告警渠道尚未创建（从未收到告警）时以系统/应用通知开关为准
    return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
}

private fun openNotificationSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        Log.w("family.notify", "open settings failed: ${e.javaClass.simpleName}")
    }
}