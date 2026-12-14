package com.alma.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmText
import com.alma.util.ApiErrorParser
import com.alma.util.ErrorMapper
import com.alma.util.FamilyRoleResolver
import com.alma.util.TokenStore
import com.alma.viewmodel.AuthViewModel
import com.alma.viewmodel.LoginOutcome

internal const val FAMILY_UNDETERMINED_MESSAGE = "服务需要更新，请稍后再试或联系家人"

/**
 * 家长端登录页（R10）：账号默认空、口令安全输入、温和错误分类与账号获取指引。
 *
 * 小屏 + 大字体 + 键盘弹出可整体滚动；角色错配/未判定不保存令牌。
 */
@Composable
fun FamilyLoginScreen(
    initialNotice: String? = null,
    onLoggedIn: () -> Unit
) {
    val context = LocalContext.current
    val vm: AuthViewModel = viewModel()
    val tokenStore = remember { TokenStore(context) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember(initialNotice) { mutableStateOf(initialNotice) }
    var loading by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(WarmBg)
            .imePadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "拾忆·守常·家长端",
                style = MaterialTheme.typography.titleLarge,
                color = WarmText
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "用家长账号登录，查看家人的近况和紧急提醒",
                fontSize = 20.sp,
                color = WarmText
            )
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("账号", fontSize = 20.sp) },
                textStyle = TextStyle(fontSize = 24.sp, color = WarmText),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("口令", fontSize = 20.sp) },
                textStyle = TextStyle(fontSize = 24.sp, color = WarmText),
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            error?.let {
                Text(
                    it,
                    fontSize = 22.sp,
                    color = Color.Red,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    if (username.isBlank() || password.isBlank()) {
                        error = "请填写账号和口令"
                    } else {
                        loading = true
                        error = null
                        vm.login(username, password, "family") { outcome ->
                            loading = false
                            when (outcome) {
                                is LoginOutcome.Success -> {
                                    when (FamilyRoleResolver.resolve(outcome.role)) {
                                        FamilyRoleResolver.Role.FAMILY -> {
                                            val token = vm.consumePendingToken()
                                            if (token.isNullOrBlank()) {
                                                error = ErrorMapper.GENERIC
                                            } else {
                                                tokenStore.saveSession(
                                                    token = token,
                                                    username = username,
                                                    savedAtMillis = System.currentTimeMillis(),
                                                    role = "family"
                                                )
                                                onLoggedIn()
                                            }
                                        }

                                        FamilyRoleResolver.Role.NON_FAMILY -> {
                                            error = ApiErrorParser.ROLE_NOT_ALLOWED_MESSAGE
                                        }

                                        FamilyRoleResolver.Role.UNDETERMINED -> {
                                            error = FAMILY_UNDETERMINED_MESSAGE
                                        }
                                    }
                                }

                                is LoginOutcome.Failure -> {
                                    error = outcome.message
                                }
                            }
                        }
                    }
                },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth().height(64.dp)
            ) {
                Text(if (loading) "登录中…" else "登录", fontSize = 24.sp)
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(
                onClick = { showGuide = !showGuide },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) {
                Text(
                    if (showGuide) "收起账号获取指引" else "怎么获得家长账号？",
                    fontSize = 22.sp
                )
            }
            if (showGuide) {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text(
                        "家长账号需要由家人或运维人员在后台开通，开通后就可以在这里登录。" +
                            "如果您还没有账号，请联系家里的年轻人或服务人员帮忙开通。",
                        fontSize = 20.sp,
                        color = WarmText,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}