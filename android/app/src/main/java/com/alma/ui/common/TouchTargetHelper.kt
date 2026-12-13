package com.alma.ui.common

import android.view.View

/** 确保控件触控热区 >= 48dp（spec 5.6-3）。 */
object TouchTargetHelper {
    fun ensureMinTouch(view: View) {
        val minPx = ElderTheme.dpToPx(view.context, ElderTheme.MIN_TOUCH_DP)
        if (view.minimumWidth < minPx) view.minimumWidth = minPx
        if (view.minimumHeight < minPx) view.minimumHeight = minPx
    }
}