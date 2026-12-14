package com.alma.system

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.alma.data.remote.ApiClient
import com.alma.data.repository.EventRepository
import com.alma.util.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 无障碍薄壳（第四轮三层拆分后的第三层）：持有连接态、安全门禁、提示与审计。
 *
 * 两个能力：
 * 1. [tapPhoneAndDial]：受控单步识图点击（spec 5.12-B）—— 界面白名单 `{桌面,拨号}`、
 *    语义命中「电话」、置信度 ≥0.75、只点一次、固定拨 10086；
 * 2. [tapByText]：通用「帮我点击」—— 按文字命中节点并点一下，工具 `tap_by_text` 调用，
 *    需老人确认后才执行，未连接服务时直接拒绝。
 *
 * 查找与落点分别由 [AccessibilityNodeScanner]、[ScreenActionExecutor] 承担。
 */
class VisionTapService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanner = AccessibilityNodeScanner()
    private val executor by lazy { ScreenActionExecutor(this) }
    private lateinit var eventRepository: EventRepository

    @Volatile
    private var interrupted = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        eventRepository = EventRepository(ApiClient.create(TokenStore(this)))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        scope.cancel()
        super.onDestroy()
    }

    /** 用户中断：立即停止后续点击与拨号。 */
    fun interrupt() {
        interrupted = true
        notifyUser("已取消")
    }

    /** 执行一次受控点击并拨 10086；返回是否点击成功。 */
    fun tapPhoneAndDial(): Boolean {
        interrupted = false
        val packageName = rootInActiveWindow?.packageName?.toString().orEmpty()
        val screenTag = screenTagOf(packageName)
        if (screenTag !in ALLOWED_SCREENS) {
            report(screenTag, 0f, STATUS_FAILED)
            notifyUser("现在不是桌面或拨号界面，我没敢乱点")
            return false
        }
        val match = scanner.findByText(rootInActiveWindow, PHONE_KEYWORD)
        val confidence = if (match?.clickable == true) CONFIDENCE_TEXT_MATCH else 0f
        if (match == null || confidence < MIN_CONFIDENCE) {
            report(screenTag, confidence, STATUS_FAILED)
            notifyUser("没找到「电话」图标，您可以让家人帮忙")
            return false
        }
        if (interrupted) {
            report(screenTag, confidence, STATUS_INTERRUPTED)
            notifyUser("已取消")
            return false
        }
        val clicked = executor.click(match.node)
        report(screenTag, confidence, if (clicked) STATUS_SUCCESS else STATUS_FAILED)
        if (clicked) {
            notifyUser("已经帮您点开电话，正在拨打 10086")
            dial(SAFE_NUMBER)
        } else {
            notifyUser("没能点开「电话」，您可以让家人帮忙")
        }
        return clicked
    }

    /**
     * 通用「帮我点击」：在当前界面按文字找节点并点一下。
     *
     * @return 是否点击成功；未找到或点不动返回 false。
     */
    fun tapByText(keyword: String): Boolean {
        val target = keyword.trim()
        if (target.isEmpty()) {
            notifyUser("您想点哪个呀？")
            return false
        }
        interrupted = false
        val match = scanner.findByText(rootInActiveWindow, target)
        if (match == null) {
            notifyUser("没找着「$target」")
            return false
        }
        if (interrupted) {
            notifyUser("已取消")
            return false
        }
        val clicked = executor.click(match.node)
        Log.i(TAG, "tapByText label=${match.label} clickable=${match.clickable} clicked=$clicked")
        if (clicked) {
            notifyUser("已经帮您点「${match.label.take(12)}」")
        } else {
            notifyUser("「$target」点不动，您自己点一下好吗？")
        }
        return clicked
    }

    private fun screenTagOf(packageName: String): String = when {
        packageName.contains("launcher") || packageName.contains("home") -> "桌面"
        packageName.contains("dialer") || packageName.contains("phone") ||
            packageName.contains("contacts") -> "拨号"
        else -> "其他"
    }

    private fun dial(number: String) {
        // 固定仅允许 10086，防止任意号码外拨
        if (number != SAFE_NUMBER) return
        val canCall = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val action = if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            // 拨号失败不抛出，审计已记录；提示用户手动拨打
            Log.w(TAG, "dial 10086 failed", e)
            notifyUser("没打开拨号，请手动拨打 10086")
        }
    }

    private fun notifyUser(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun report(screenTag: String, confidence: Float, status: String) {
        try {
            if (!::eventRepository.isInitialized) return
            val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())
            scope.launch {
                try {
                    eventRepository.reportVisionTap(
                        triggerAt = now,
                        targetScreen = screenTag,
                        recognizedElement = PHONE_KEYWORD,
                        confidence = confidence,
                        action = ACTION_DESCRIPTION,
                        dialNumber = SAFE_NUMBER,
                        resultStatus = status,
                        interruptedByUser = status == STATUS_INTERRUPTED,
                        screenshotRef = null
                    )
                } catch (e: Exception) {
                    // 审计上报失败不影响本地结果，仅记录（S13 由待补发队列承接）
                    Log.w(TAG, "vision-tap audit report failed", e)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "vision-tap audit dispatch failed", e)
        }
    }

    companion object {
        private const val TAG = "vision.tap"

        @Volatile
        var instance: VisionTapService? = null

        private const val PHONE_KEYWORD = "电话"
        private const val SAFE_NUMBER = "10086"
        private const val ACTION_DESCRIPTION = "点击电话图标并拨打 10086"
        private const val CONFIDENCE_TEXT_MATCH = 0.9f
        private const val MIN_CONFIDENCE = 0.75f
        private const val STATUS_SUCCESS = "成功"
        private const val STATUS_FAILED = "失败"
        private const val STATUS_INTERRUPTED = "中断"
        private val ALLOWED_SCREENS = setOf("桌面", "拨号")
    }
}