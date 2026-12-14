package com.alma.system

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** 视觉识别候选元素：仅承载脱敏结论 + 本地节点句柄，不携带原图。 */
data class VisionCandidate(
    val element: String,
    val bounds: Rect?,
    val confidence: Float,
    val screenTag: String,
    val node: AccessibilityNodeInfo? = null
)

/**
 * 识图分析扩展点（spec 5.12-10/15）。
 *
 * 安全红线：仅返回脱敏判定结论（元素语义/置信度/界面标签），**绝不上传原图**。
 * 若后续接入本地 OCR/视觉模型，在此实现；点击仍受 [VisionTapService] 白名单与置信度门禁约束。
 */
interface VisionAnalyzer {
    fun analyze(screenshot: Bitmap?): VisionCandidate?
}

/** OCR 扩展点默认安全实现：不做识别，返回 null → 上层不点击并温和提示。 */
class DisabledVisionAnalyzer : VisionAnalyzer {
    override fun analyze(screenshot: Bitmap?): VisionCandidate? = null
}

/**
 * 默认屏幕理解实现（spec 5.12-10 的安全替代路径）：**读无障碍节点树而非截图**。
 *
 * 判定：节点 text/contentDescription 精确包含「电话」且 `isClickable` → 置信度 0.9；
 * 找不到返回 null。因不采集屏幕像素，天然满足「不存原图、不留明文截图」的隐私要求。
 * 仅由 [VisionTapService] 在界面白名单内调用。
 */
class AccessibilityVisionAnalyzer {

    fun findPhoneNode(root: AccessibilityNodeInfo?, screenTag: String): VisionCandidate? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited += 1
            val label = node.text?.toString().orEmpty() +
                node.contentDescription?.toString().orEmpty()
            if (label.contains(PHONE_KEYWORD) && node.isClickable) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                return VisionCandidate(
                    element = PHONE_KEYWORD,
                    bounds = bounds,
                    confidence = CONFIDENCE_TEXT_MATCH,
                    screenTag = screenTag,
                    node = node
                )
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    companion object {
        const val PHONE_KEYWORD = "电话"
        const val CONFIDENCE_TEXT_MATCH = 0.9f
        private const val MAX_NODES = 500
    }
}