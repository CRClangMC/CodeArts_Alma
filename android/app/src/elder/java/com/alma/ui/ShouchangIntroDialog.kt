package com.alma.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp

/** 守常介绍弹窗：文案逐字固定（spec 5.10-6）。 */
@Composable
fun ShouchangIntroDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("守常 · 静默守护", fontSize = 26.sp) },
        text = {
            Text(
                "守常已转入后台静默守护。当您长时间未操作或遇到危险，它会自动通知家人。它不打扰，只守护。",
                fontSize = 24.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("我知道啦", fontSize = 24.sp) }
        },
    )
}