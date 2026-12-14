package com.alma.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alma.data.remote.ApiClient
import com.alma.system.ForegroundGuardService
import com.alma.system.GuardPrefs
import com.alma.system.SystemCapabilities
import com.alma.system.VisionTapService
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmText
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/**
 * 权限与隐私引导（spec 5.12-13 / 5.12.3-1/5/9）。
 *
 * 原则：**默认不开启**；逐项说明用途与隐私边界；拒绝即降级并给出替代路径。
 */
@Composable
fun PermissionGuideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    var showVisionConfirm by remember { mutableStateOf(false) }
    val guardPrefs = remember { GuardPrefs(context) }
    var fallGuardOn by remember { mutableStateOf(guardPrefs.guardEnabled) }

    // 家属同步开关（默认关闭，隐私优先）
    val api = remember { ApiClient.create(TokenStore(context)) }
    val scope = rememberCoroutineScope()
    var shareItinerary by remember { mutableStateOf(false) }
    var shareSummary by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val data = api.getPrivacy().data
            shareItinerary = data?.shareItinerary ?: false
            shareSummary = data?.shareSummary ?: false
        } catch (e: Exception) {
            // 离线或未登录：保持默认关闭，不阻断页面
            Log.w("privacy", "load privacy failed: ${e.javaClass.simpleName}")
        }
    }

    fun savePrivacy(field: String, enabled: Boolean) {
        scope.launch {
            try {
                api.updatePrivacy(mapOf(field to enabled))
            } catch (e: Exception) {
                Log.w("privacy", "save privacy failed: ${e.javaClass.simpleName}")
                Toast.makeText(context, "没保存上，您再试一次好吗？", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 从系统设置返回时重新读取授权状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh += 1
                // 服务被系统回收后，回到页面时按用户已开启的意愿补启动
                if (guardPrefs.guardEnabled && !ForegroundGuardService.isRunning) {
                    ForegroundGuardService.start(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }


    val overlayOn = remember(refresh) { SystemCapabilities.canDrawOverlays(context) }
    val accessibilityOn = remember(refresh) { SystemCapabilities.isAccessibilityEnabled(context) }
    val notificationsOn = remember(refresh) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val callOn = remember(refresh) { isGranted(context, Manifest.permission.CALL_PHONE) }
    val micOn = remember(refresh) { isGranted(context, Manifest.permission.RECORD_AUDIO) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh += 1 }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WarmBg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Text("权限与隐私", style = MaterialTheme.typography.titleLarge, color = WarmText)
        Spacer(Modifier.height(8.dp))
        Text("这些能力默认都是关闭的，您同意后才开启", fontSize = 22.sp, color = WarmText)
        Spacer(Modifier.height(12.dp))

        PermissionRow(
            title = "桌面大字提醒（悬浮窗）",
            desc = "吃药、摔倒、日程提醒时，即使 App 在后台也能在桌面上弹出大字提醒。" +
                "若不开，只会在应用内或通知里提示。",
            granted = overlayOn,
            onAction = { SystemCapabilities.openOverlaySettings(context) }
        )

        PermissionRow(
            title = "帮您打开电话（屏幕读取）",
            desc = "只在桌面或拨号界面寻找「电话」图标，点一下并拨打 10086；" +
                "不点其他东西、不打开别的应用、不留截图。",
            granted = accessibilityOn,
            onAction = { SystemCapabilities.openAccessibilitySettings(context) }
        )

        PermissionRow(
            title = "通知提醒",
            desc = "用于发送吃药提醒、家人关怀和紧急提示。",
            granted = notificationsOn,
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                } else {
                    SystemCapabilities.openNotificationSettings(context)
                }
            }
        )

        PermissionRow(
            title = "拨打电话 / 联系人",
            desc = "用于紧急呼叫、一键联系家人；拨号前一定会先征求您同意。",
            granted = callOn,
            onAction = { permissionLauncher.launch(SystemCapabilities.runtimePermissionsForCall()) }
        )

        PermissionRow(
            title = "麦克风",
            desc = "用于按住说话和识别您的声音。",
            granted = micOn,
            onAction = { permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        )

        PermissionRow(
            title = "屏幕截图",
            desc = "当前版本只读取界面文字，不需要截图，也不会保存任何画面。",
            granted = false,
            onAction = null
        )

        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("守常守护（后台）", fontSize = 24.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = fallGuardOn,
                        onCheckedChange = { on ->
                            fallGuardOn = on
                            guardPrefs.guardEnabled = on
                            if (on) {
                                ForegroundGuardService.start(context)
                            } else {
                                ForegroundGuardService.stop(context)
                            }
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "摔倒、长时间没说话、危急求助都会及时提醒家人。" +
                        "开启后前台服务常驻，退出应用也继续守护；关闭后立即停止监测。",
                    fontSize = 20.sp
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("给家人的同步", fontSize = 24.sp)
                Spacer(Modifier.height(4.dp))
                Text("关掉后家人那边只会显示「对方已保护隐私」", fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("行程同步", fontSize = 22.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = shareItinerary,
                        onCheckedChange = { on ->
                            shareItinerary = on
                            savePrivacy("share_itinerary", on)
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("对话摘要同步", fontSize = 22.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = shareSummary,
                        onCheckedChange = { on ->
                            shareSummary = on
                            savePrivacy("share_summary", on)
                        }
                    )
                }
            }
        }

        OutlinedButton(
            onClick = {
                if (!accessibilityOn || VisionTapService.instance == null) {
                    Toast.makeText(
                        context, "还没开启「屏幕读取」能力，暂时不能帮您点电话", Toast.LENGTH_LONG
                    ).show()
                } else {
                    showVisionConfirm = true
                }
            },
            modifier = Modifier.fillMaxWidth().height(60.dp).padding(top = 8.dp)
        ) {
            Text("试用：帮我打开电话", fontSize = 22.sp)
        }

        Spacer(Modifier.height(16.dp))
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(60.dp)) {
            Text("返回", fontSize = 24.sp)
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showVisionConfirm) {
        AlertDialog(
            onDismissRequest = { showVisionConfirm = false },
            title = { Text("即将帮您拨打 10086", fontSize = 26.sp) },
            text = { Text("只拨打 10086，点「取消」就不打。", fontSize = 22.sp) },
            confirmButton = {
                TextButton(onClick = {
                    showVisionConfirm = false
                    VisionTapService.instance?.tapPhoneAndDial()
                }) { Text("继续", fontSize = 22.sp) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showVisionConfirm = false
                    VisionTapService.instance?.interrupt()
                }) { Text("取消", fontSize = 22.sp) }
            }
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    onAction: (() -> Unit)?
) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 24.sp, modifier = Modifier.weight(1f))
                Text(
                    text = if (granted) "已开启" else "未开启",
                    fontSize = 20.sp,
                    color = if (granted) Color(0xFF2E7D32) else Color(0xFFB3261E)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(desc, fontSize = 20.sp)
            if (!granted && onAction != null) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { Text("去开启", fontSize = 22.sp) }
            }
        }
    }
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED