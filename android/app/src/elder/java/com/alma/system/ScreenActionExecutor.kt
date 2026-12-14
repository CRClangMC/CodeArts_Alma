package com.alma.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 屏幕动作执行（第四轮拆出的第二层）：只负责把「一次点击」落到实处。
 *
 * 顺序：节点 `ACTION_CLICK` → 上溯 ≤6 层可点击祖先 → `dispatchGesture` 点节点中心兜底。
 * 不负责查找、不负责提示、不写审计；失败只返回 false。
 */
class ScreenActionExecutor(private val service: AccessibilityService) {

    fun click(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val target = clickableSelfOrAncestor(node)
        if (target != null && performClick(target)) return true
        return clickByGesture(node)
    }

    private fun clickableSelfOrAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < MAX_ANCESTOR_DEPTH) {
            if (current.isClickable) return current
            current = current.parent
            depth += 1
        }
        return null
    }

    private fun performClick(node: AccessibilityNodeInfo): Boolean = try {
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    } catch (e: Exception) {
        Log.w(TAG, "performAction click failed", e)
        false
    }

    private fun clickByGesture(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, GESTURE_DURATION_MS))
            .build()
        return try {
            service.dispatchGesture(gesture, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "dispatchGesture failed", e)
            false
        }
    }

    companion object {
        private const val TAG = "screen.action"
        private const val MAX_ANCESTOR_DEPTH = 6
        private const val GESTURE_DURATION_MS = 60L
    }
}