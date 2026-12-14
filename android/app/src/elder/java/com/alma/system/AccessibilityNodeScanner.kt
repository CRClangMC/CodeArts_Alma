package com.alma.system

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** 节点命中结果：仅本地句柄，不携带截图、不外传。 */
data class NodeMatch(
    val node: AccessibilityNodeInfo,
    val label: String,
    val bounds: Rect,
    val clickable: Boolean
)

/**
 * 无障碍节点树扫描（第四轮从 VisionTapService 拆出的第一层）。
 *
 * 只 BFS 读取 `text` / `contentDescription`，不截图、不落盘、无副作用。
 * 命中优先返回「自身或祖先可点击」的节点，让 [ScreenActionExecutor] 有的放矢。
 */
class AccessibilityNodeScanner {

    /**
     * 按文字查找节点。
     *
     * @param exact true 为完整相等（忽略大小写），false 为包含匹配。
     * @return 优先可点击命中；否则返回第一个文字命中（可能不可点）；都没有返回 null。
     */
    fun findByText(
        root: AccessibilityNodeInfo?,
        keyword: String,
        exact: Boolean = false
    ): NodeMatch? {
        val target = keyword.trim()
        if (root == null || target.isEmpty()) return null
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0
        var fallback: NodeMatch? = null
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            visited += 1
            val label = labelOf(node)
            if (label.isNotEmpty() && matches(label, target, exact)) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                val clickable = hasClickableSelfOrAncestor(node)
                val match = NodeMatch(node = node, label = label, bounds = bounds, clickable = clickable)
                if (clickable) return match
                if (fallback == null) fallback = match
            }
            if (depth < MAX_DEPTH) {
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.addLast(it to depth + 1) }
                }
            }
        }
        return fallback
    }

    private fun labelOf(node: AccessibilityNodeInfo): String =
        (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).trim()

    private fun matches(label: String, target: String, exact: Boolean): Boolean =
        if (exact) {
            label.equals(target, ignoreCase = true)
        } else {
            label.contains(target, ignoreCase = true)
        }

    private fun hasClickableSelfOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < MAX_ANCESTOR_DEPTH) {
            if (current.isClickable) return true
            current = current.parent
            depth += 1
        }
        return false
    }

    companion object {
        private const val MAX_NODES = 500
        private const val MAX_DEPTH = 30
        private const val MAX_ANCESTOR_DEPTH = 6
    }
}