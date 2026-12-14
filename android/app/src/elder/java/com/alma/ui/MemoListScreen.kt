package com.alma.ui

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alma.tool.local.ReminderStore
import com.alma.tool.local.ShoppingEntry
import com.alma.tool.local.ShoppingListStore
import com.alma.ui.theme.WarmBg
import com.alma.ui.theme.WarmGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「我的备忘清单」：展示知叙帮老人记下的闹钟 / 吃药 / 日程，以及买菜清单。
 *
 * R9-T1 根因修复：此前买菜条目以**文本内容**作 LazyColumn key（`"s:$it"`），
 * 同名两条即触发 Compose 重复 key 崩溃；现改用数据库主键 `"s:${id}"`，
 * 并从数据层保证 id 唯一。加载移入 IO 线程，仅捕获 SQLiteException 转人话错误态。
 */
@Composable
fun MemoListScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ReminderStore(context) }
    val shopping = remember { ShoppingListStore(context) }
    val scope = rememberCoroutineScope()

    var reminders by remember { mutableStateOf<List<ReminderStore.Reminder>>(emptyList()) }
    var entries by remember { mutableStateOf<List<ShoppingEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ReminderStore.Reminder?>(null) }
    var pendingShoppingDelete by remember { mutableStateOf<ShoppingEntry?>(null) }

    LaunchedEffect(Unit) {
        val startedAt = System.currentTimeMillis()
        val result = withContext(Dispatchers.IO) {
            try {
                store.list() to shopping.list()
            } catch (e: SQLiteException) {
                Log.w(TAG, "load failed: ${e.javaClass.simpleName}")
                null
            }
        }
        if (result == null) {
            loadError = true
        } else {
            reminders = result.first
            entries = result.second
            Log.i(
                TAG,
                "load ms=${System.currentTimeMillis() - startedAt} " +
                    "reminders=${result.first.size} shopping=${result.second.size}"
            )
        }
        loaded = true
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("要删掉这条备忘吗？", fontSize = 24.sp) },
            text = { Text(target.title, fontSize = 22.sp) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { store.delete(target.id) }
                            reminders = withContext(Dispatchers.IO) { store.list() }
                        } catch (e: SQLiteException) {
                            Log.w(TAG, "delete reminder failed: ${e.javaClass.simpleName}")
                            loadError = true
                        }
                    }
                }) { Text("删掉", fontSize = 24.sp) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("留着", fontSize = 24.sp) }
            },
        )
    }

    pendingShoppingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingShoppingDelete = null },
            title = { Text("要把它从清单里去掉吗？", fontSize = 24.sp) },
            text = { Text(target.text, fontSize = 22.sp) },
            confirmButton = {
                TextButton(onClick = {
                    pendingShoppingDelete = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { shopping.removeById(target.id) }
                            entries = withContext(Dispatchers.IO) { shopping.list() }
                        } catch (e: SQLiteException) {
                            Log.w(TAG, "delete shopping failed: ${e.javaClass.simpleName}")
                            loadError = true
                        }
                    }
                }) { Text("去掉", fontSize = 24.sp) }
            },
            dismissButton = {
                TextButton(onClick = { pendingShoppingDelete = null }) {
                    Text("留着", fontSize = 24.sp)
                }
            },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(WarmBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回", fontSize = 22.sp) }
            Text(
                "我的备忘清单",
                fontSize = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "知叙帮您记着这些事",
            fontSize = 20.sp,
            color = Color(0xFF6B6B6B),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        when {
            !loaded && !loadError -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("正在打开…", fontSize = 24.sp, color = Color(0xFF8A8A8A))
            }

            loadError -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "清单暂时打不开，稍后再试",
                        fontSize = 24.sp,
                        textAlign = TextAlign.Center,
                        color = Color(0xFF8A4B00),
                    )
                    TextButton(onClick = onBack) { Text("返回", fontSize = 24.sp) }
                }
            }

            reminders.isEmpty() && entries.isEmpty() -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "还没有备忘\n跟知叙说一声就记下了",
                    fontSize = 24.sp,
                    lineHeight = 36.sp,
                    textAlign = TextAlign.Center,
                    color = Color(0xFF8A8A8A),
                )
            }

            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            ) {
                if (reminders.isNotEmpty()) {
                    item(key = "section-reminder") { SectionTitle("闹钟和提醒") }
                    items(reminders, key = { "r:${it.id}" }) { item ->
                        MemoRow(item = item, onDelete = { pendingDelete = item })
                    }
                }
                if (entries.isNotEmpty()) {
                    item(key = "section-shopping") { SectionTitle("买菜清单") }
                    items(entries, key = { "s:${it.id}" }) { entry ->
                        ShoppingRow(entry = entry, onDelete = { pendingShoppingDelete = entry })
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 22.sp,
        color = Color(0xFF2E7D32),
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun MemoRow(item: ReminderStore.Reminder, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(WarmGreen, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(typeLabel(item.type), fontSize = 18.sp, color = Color(0xFF2E7D32))
            Text(
                item.title,
                fontSize = 24.sp,
                lineHeight = 32.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.timeText.isNotBlank()) {
                Text(item.timeText, fontSize = 20.sp, color = Color(0xFF5C5C5C))
            }
        }
        TextButton(onClick = onDelete) { Text("删除", fontSize = 20.sp) }
    }
}

@Composable
private fun ShoppingRow(entry: ShoppingEntry, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(WarmGreen, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            entry.text,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDelete) { Text("删除", fontSize = 20.sp) }
    }
}

private fun typeLabel(type: String): String = when (type) {
    ReminderStore.TYPE_ALARM -> "闹钟"
    ReminderStore.TYPE_MEDICATION -> "吃药提醒"
    ReminderStore.TYPE_SCHEDULE -> "日程"
    else -> "备忘"
}

private const val TAG = "ui.memo"