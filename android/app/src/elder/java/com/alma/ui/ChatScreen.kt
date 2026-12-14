package com.alma.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alma.speech.TtsSpeedProfile
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmGreen
import com.alma.ui.theme.WarmText
import com.alma.viewmodel.ChatUiMessage
import com.alma.viewmodel.ChatViewModel
import com.alma.viewmodel.VoiceState
import kotlinx.coroutines.delay

/**
 * 对话页（Compose）：流式气泡 + 按住说话语音闭环 + 工具动作卡片 + 敏感动作确认。
 *
 * 第四轮重排（根因 #3）：顶栏标题 `weight` 单行省略、右侧大喇叭开关；
 * 整页 `imePadding` 避免键盘遮挡输入框；气泡 `widthIn(max)` 防止长句铺满整屏。
 */
@Composable
fun ChatScreen(onBack: () -> Unit, onOpenMemo: () -> Unit) {
    val vm: ChatViewModel = viewModel()
    val messages by vm.messages.collectAsState()
    val voiceState by vm.voiceState.collectAsState()
    val hint by vm.hint.collectAsState()
    val pendingConfirm by vm.pendingConfirm.collectAsState()
    val speakEnabled by vm.speakEnabled.collectAsState()
    val speechSpeed by vm.speechSpeed.collectAsState()
    val prefill by vm.prefill.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    // 退到后台即归档：提炼摘要写 RDS，并清空本地与 Redis 上下文
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                vm.onAppBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // R9-T3.6：进入聊天页即后台预热识别引擎（只加载模型、不开麦、不提示），
    // 让老人第一次按下的那一刻引擎已就绪，避免开头几个字落入加载空窗。
    LaunchedEffect(Unit) { vm.prepareVoice() }

    // R9-T4：识别不完整（或关闭自动发送）时把文本回填输入框并聚焦，老人可改字或直接发送
    LaunchedEffect(prefill) {
        val pending = prefill ?: return@LaunchedEffect
        input = pending.text
        focusRequester.requestFocus()
        vm.consumePrefill(pending.seq)
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    pendingConfirm?.let { prompt ->
        var remaining by remember(prompt) { mutableStateOf(prompt.countdownSeconds) }
        LaunchedEffect(prompt) {
            if (prompt.countdownSeconds > 0) {
                while (remaining > 0) {
                    delay(1000L)
                    remaining -= 1
                }
                vm.confirmPending(true)
            }
        }
        AlertDialog(
            onDismissRequest = { vm.confirmPending(false) },
            title = { Text("请确认一下", fontSize = 26.sp) },
            text = {
                val tail = if (prompt.countdownSeconds > 0) "\n\n（还剩 $remaining 秒）" else ""
                Text(prompt.message + tail, fontSize = 22.sp)
            },
            confirmButton = {
                TextButton(onClick = { vm.confirmPending(true) }) { Text("好的", fontSize = 24.sp) }
            },
            dismissButton = {
                TextButton(onClick = { vm.confirmPending(false) }) { Text("取消", fontSize = 24.sp) }
            }
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(WarmBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回", fontSize = 22.sp) }
            Text(
                "和知叙聊天",
                fontSize = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 大喇叭开关：关闭后知叙只显示文字、不出声
            TextButton(onClick = { vm.setSpeakEnabled(!speakEnabled) }) {
                Text(
                    if (speakEnabled) "播报：开" else "播报：关",
                    fontSize = 20.sp,
                    color = if (speakEnabled) WarmText else Color(0xFF8A8A8A),
                    maxLines = 1,
                )
            }
        }
        // R9-05 语速三档：慢 1.50（回退基线）/ 中 1.70（默认）/ 快 1.85，触控 ≥48dp、字号 24sp
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("语速", fontSize = 20.sp, color = WarmText)
            listOf(
                "慢" to TtsSpeedProfile.SPEED_SLOW,
                "中" to TtsSpeedProfile.SPEED_DEFAULT,
                "快" to TtsSpeedProfile.SPEED_FAST,
            ).forEach { (label, value) ->
                val selected = kotlin.math.abs(speechSpeed - value) < 0.01f
                TextButton(
                    onClick = { vm.setSpeechSpeed(value) },
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) WarmGreen else Color.Transparent),
                ) {
                    Text(
                        if (selected) "✓ $label" else label,
                        fontSize = 24.sp,
                        color = if (selected) WarmText else Color(0xFF8A8A8A),
                        maxLines = 1,
                    )
                }
            }
        }
        Button(
            onClick = onOpenMemo,
            colors = ButtonDefaults.buttonColors(
                containerColor = WarmGreen,
                contentColor = WarmText,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(56.dp),
        ) {
            Text(
                "我的备忘清单",
                fontSize = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            items(messages, key = { it.id }) { m -> MessageBubble(m) }
        }
        hint?.let {
            Text(
                it,
                fontSize = 24.sp,
                color = Color(0xFF8A4B00),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                placeholder = { Text("在这里打字，或按住说话") },
            )
            Button(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        input = ""
                        vm.sendText(text)
                    }
                },
                modifier = Modifier.padding(start = 8.dp).height(64.dp),
            ) {
                Text("发送", fontSize = 24.sp)
            }
        }
        // 语音按钮（根因 #4）：Material3 Button 内部 clickable 会在 Main pass 先消费 down，
        // 使外层 pointerInput 的 detectTapGestures（requireUnconsumed=true）收不到按下、onPress 永不触发。
        // 故改用无 clickable 的 Box，按压时变色提供视觉反馈。
        var voicePressed by remember { mutableStateOf(false) }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .height(76.dp)
                .clip(RoundedCornerShape(38.dp))
                .background(if (voicePressed) Color(0xFF2E7D32) else WarmGreen)
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        voicePressed = true
                        vm.startVoice()
                        tryAwaitRelease()
                        voicePressed = false
                        vm.stopVoice()
                    })
                },
        ) {
            Text(
                voiceButtonText(voiceState),
                fontSize = 24.sp,
                color = WarmText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MessageBubble(m: ChatUiMessage) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = if (m.isUser) Arrangement.End else Arrangement.Start,
    ) {
        val display = if (m.streaming && m.text.isEmpty()) "……" else m.text
        val background = when {
            m.isUser -> Color(0xFF0B4FBF)
            m.isAction -> WarmGreen
            else -> Color(0xFFFFF3E0)
        }
        Text(
            if (m.isAction) "✓ $display" else display,
            fontSize = 22.sp,
            color = if (m.isUser) Color.White else Color(0xFF111111),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(background, RoundedCornerShape(16.dp))
                .padding(12.dp),
        )
    }
}

private fun voiceButtonText(state: VoiceState): String = when (state) {
    VoiceState.IDLE -> "按住说话"
    VoiceState.RECORDING -> "正在听您说…松手发送"
    VoiceState.RECOGNIZING -> "正在听清…"
    VoiceState.SENDING -> "知叙正在想…"
    VoiceState.TOOL_RUNNING -> "知叙正在办…"
    VoiceState.SPEAKING -> "知叙正在说…按住可打断"
}