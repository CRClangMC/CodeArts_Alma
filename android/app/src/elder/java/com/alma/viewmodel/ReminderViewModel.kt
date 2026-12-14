package com.alma.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alma.data.model.NotificationItem
import com.alma.data.remote.ApiClient
import com.alma.util.ErrorMapper
import com.alma.util.TokenStore
import kotlinx.coroutines.launch

/** 守常提醒状态。 */
class ReminderViewModel(app: Application) : AndroidViewModel(app) {
    private val tokenStore = TokenStore(app)
    private val api = ApiClient.create(tokenStore)

    fun loadNotifications(
        onDone: (List<NotificationItem>) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                onDone(api.notifications(true).data?.items ?: emptyList())
            } catch (e: Exception) {
                onError(ErrorMapper.message(e))
            }
        }
    }

    fun ack(id: String) {
        viewModelScope.launch {
            try {
                api.ack(id)
            } catch (e: Exception) {
                // 回执失败不阻断用户查看，下次拉取仍可见
            }
        }
    }
}