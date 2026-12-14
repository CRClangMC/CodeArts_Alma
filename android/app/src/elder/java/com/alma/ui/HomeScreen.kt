package com.alma.ui

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alma.ui.theme.WarmBg


/**
 * 首页：超大语音入口 + 守常介绍弹窗（固定文案）+ 权限与隐私入口。
 *
 * 第四轮重排（根因 #2）：整页放进 [verticalScroll]，系统字体放大或小屏时改为滚动，
 * 不再靠「居中 + 固定 Spacer」把内容压出屏幕；文字统一限制行数并加行高。
 */
@Composable
fun HomeScreen(
    onOpenChat: () -> Unit,
    onOpenFamily: () -> Unit,
    onOpenPermissions: () -> Unit,
    onLogout: () -> Unit
) {
    var showIntro by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WarmBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Text(
            "您好呀，我是知叙，想您了就聊聊天吧",
            style = MaterialTheme.typography.titleLarge,
            lineHeight = 40.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onOpenChat,
            shape = CircleShape,
            modifier = Modifier.size(200.dp),
        ) {
            Text(
                "和知叙\n聊天",
                fontSize = 30.sp,
                lineHeight = 38.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
        Spacer(Modifier.height(28.dp))
        HomeActionButton("了解「守常」", onClick = { showIntro = true })
        Spacer(Modifier.height(14.dp))
        HomeActionButton("家人关怀", onClick = onOpenFamily)
        Spacer(Modifier.height(14.dp))
        HomeActionButton("权限与隐私", onClick = onOpenPermissions)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onLogout) { Text("退出登录", fontSize = 20.sp) }
        Spacer(Modifier.height(16.dp))
    }

    if (showIntro) {
        ShouchangIntroDialog(onDismiss = { showIntro = false })
    }
}

/** 整宽大按钮：固定高度 + 单行省略，避免字体放大后文字被裁切。 */
@Composable
private fun HomeActionButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(68.dp),
    ) {
        Text(
            text,
            fontSize = 26.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}