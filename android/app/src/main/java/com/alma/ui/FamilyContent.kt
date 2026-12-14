package com.alma.ui

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alma.data.model.BindElderRequest
import com.alma.data.model.ElderItem
import com.alma.data.model.ElderOverviewDto
import com.alma.data.remote.ApiClient
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmText
import com.alma.util.ApiErrorParser
import com.alma.util.ErrorMapper
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/**
 * 家人关怀业务主体（老人端与家长端共用）：绑定老人 → 已绑定列表 → 查看近况 → 解绑。
 *
 * - 不直接依赖老人端服务：绑定状态变化通过 [onBindingChanged] 回调，告警通道刷新通过 [onChannelRefresh] 回调；
 * - 隐私边界：近况由后端按老人端开关裁剪，`protected=true` 时只显示「对方已保护隐私」，客户端不做任何绕过；
 * - 错误文案统一由 [ErrorMapper] 输出，技术细节只写脱敏日志（不打印老人账号名、摘要正文、姓名、手机号）。
 */
@Composable
fun FamilyContent(
    onBack: (() -> Unit)? = null,
    onBindingChanged: (Boolean) -> Unit = {},
    onChannelRefresh: () -> Unit = {},
    applySystemBarPadding: Boolean = true
) {
    val context = LocalContext.current
    val api = remember { ApiClient.create(TokenStore(context)) }
    val scope = rememberCoroutineScope()

    var elders by remember { mutableStateOf<List<ElderItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var username by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf<ElderOverviewDto?>(null) }
    var pendingUnbind by remember { mutableStateOf<ElderItem?>(null) }

    fun refresh(notifyChannel: Boolean = false) {
        scope.launch {
            loading = true
            val started = System.currentTimeMillis()
            try {
                val items = api.listElders().data?.items.orEmpty()
                elders = items
                loadError = null
                onBindingChanged(items.isNotEmpty())
                if (notifyChannel) onChannelRefresh()
                Log.i(
                    TAG_OVERVIEW,
                    "family.overview action=list result=ok elapsedMs=${System.currentTimeMillis() - started}"
                )
            } catch (e: Exception) {
                loadError = ApiErrorParser.toMessage(e)
                Log.w(
                    TAG_OVERVIEW,
                    "family.overview action=list result=${errorKind(e)} " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, loadError, Toast.LENGTH_SHORT).show()
            } finally {
                loading = false
            }
        }
    }

    fun bind() {
        val name = username.trim()
        if (name.isEmpty()) {
            Toast.makeText(context, "先输入家人的账号", Toast.LENGTH_SHORT).show()
            return
        }
        if (busy) return
        busy = true
        scope.launch {
            val started = System.currentTimeMillis()
            try {
                api.bindElder(BindElderRequest(name))
                username = ""
                onBindingChanged(true)
                onChannelRefresh()
                Log.i(
                    TAG_BIND,
                    "family.bind action=bind result=ok elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, "绑定好了，家人的紧急提醒会及时送达", Toast.LENGTH_LONG).show()
                refresh()
            } catch (e: Exception) {
                Log.w(
                    TAG_BIND,
                    "family.bind action=bind result=${errorKind(e)} " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, ApiErrorParser.toMessage(e), Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    fun openOverview(item: ElderItem) {
        scope.launch {
            val started = System.currentTimeMillis()
            val elderRef = Integer.toHexString(item.elderId.hashCode())
            try {
                overview = api.elderOverview(item.elderId).data
                Log.i(
                    TAG_OVERVIEW,
                    "family.overview action=detail result=ok elderRef=$elderRef " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
            } catch (e: Exception) {
                Log.w(
                    TAG_OVERVIEW,
                    "family.overview action=detail result=${errorKind(e)} elderRef=$elderRef " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, ApiErrorParser.toMessage(e), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun unbind(item: ElderItem) {
        scope.launch {
            val started = System.currentTimeMillis()
            val elderRef = Integer.toHexString(item.elderId.hashCode())
            try {
                api.unbindElder(item.elderId)
                pendingUnbind = null
                Log.i(
                    TAG_UNBIND,
                    "family.unbind action=unbind result=ok elderRef=$elderRef " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, "已解除绑定", Toast.LENGTH_SHORT).show()
                refresh(notifyChannel = true)
            } catch (e: Exception) {
                Log.w(
                    TAG_UNBIND,
                    "family.unbind action=unbind result=${errorKind(e)} elderRef=$elderRef " +
                        "elapsedMs=${System.currentTimeMillis() - started}"
                )
                Toast.makeText(context, ApiErrorParser.toMessage(e), Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val baseModifier = Modifier
        .fillMaxSize()
        .background(WarmBg)
    val insetModifier = if (applySystemBarPadding) {
        baseModifier.statusBarsPadding().navigationBarsPadding()
    } else {
        baseModifier
    }
    Column(
        modifier = insetModifier
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Text("家人关怀", fontSize = 26.sp, color = WarmText)
        Spacer(Modifier.height(8.dp))
        Text("输入家人的账号并绑定，就能看到他的近况和紧急提醒", fontSize = 22.sp, color = WarmText)
        Spacer(Modifier.height(16.dp))

        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("绑定家人", fontSize = 24.sp, color = WarmText)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("家人的账号", fontSize = 20.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { bind() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                ) {
                    Text(if (busy) "正在绑定…" else "绑定", fontSize = 24.sp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("已绑定的家人", fontSize = 24.sp, color = WarmText)
        Spacer(Modifier.height(8.dp))

        when {
            loading -> Text("正在读取…", fontSize = 22.sp, color = WarmText)
            elders.isEmpty() && loadError != null -> Column {
                Text(loadError ?: ErrorMapper.GENERIC, fontSize = 22.sp, color = WarmText)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { refresh() },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { Text("再试一次", fontSize = 24.sp) }
            }
            elders.isEmpty() -> Column {
                Text("还没有绑定家人", fontSize = 24.sp, color = WarmText)
                Spacer(Modifier.height(8.dp))
                Text(
                    "在上面的方框里填上家人的账号，点「绑定」就可以开始了",
                    fontSize = 20.sp,
                    color = WarmText
                )
            }
            else -> elders.forEach { item ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(item.elderUsername, fontSize = 24.sp, color = WarmText)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { openOverview(item) },
                                modifier = Modifier.weight(1f).height(56.dp)
                            ) { Text("查看近况", fontSize = 24.sp) }
                            OutlinedButton(
                                onClick = { pendingUnbind = item },
                                modifier = Modifier.weight(1f).height(56.dp)
                            ) { Text("解除绑定", fontSize = 24.sp) }
                        }
                    }
                }
            }
        }

        if (onBack != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Text("返回", fontSize = 24.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    overview?.let { data ->
        AlertDialog(
            onDismissRequest = { overview = null },
            title = { Text("${data.elderUsername} 的近况", fontSize = 26.sp) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (data.isProtected) {
                        Text("对方已保护隐私", fontSize = 22.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("家人关闭了行程和对话摘要同步，等他打开后就能看到。", fontSize = 20.sp)
                    } else {
                        Text(
                            "行程同步：" + if (data.shareItinerary) "已开启" else "未开启",
                            fontSize = 20.sp
                        )
                        Text(
                            "对话摘要同步：" + if (data.shareSummary) "已开启" else "未开启",
                            fontSize = 20.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        val summaries = data.summaries.orEmpty()
                        if (summaries.isEmpty()) {
                            Text("暂时还没有可看的摘要", fontSize = 20.sp)
                        } else {
                            summaries.forEach { summary ->
                                Text(
                                    "· $summary",
                                    fontSize = 20.sp,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { overview = null }) { Text("知道了", fontSize = 22.sp) }
            }
        )
    }

    pendingUnbind?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingUnbind = null },
            title = { Text("解除和 ${item.elderUsername} 的绑定？", fontSize = 24.sp) },
            text = { Text("解除后就收不到他的紧急提醒了。", fontSize = 20.sp) },
            confirmButton = {
                TextButton(onClick = { unbind(item) }) { Text("解除", fontSize = 22.sp) }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnbind = null }) { Text("再想想", fontSize = 22.sp) }
            }
        )
    }
}

private fun errorKind(e: Throwable): String = ApiErrorParser.parse(e).kind.name

private const val TAG_BIND = "family.bind"
private const val TAG_UNBIND = "family.unbind"
private const val TAG_OVERVIEW = "family.overview"