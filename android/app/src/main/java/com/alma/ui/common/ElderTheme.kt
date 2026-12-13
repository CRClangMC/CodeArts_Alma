package com.alma.ui.common

import android.content.Context
import android.util.TypedValue

/** 适老化全局设计令牌：正文 >= 24sp、触控 >= 48dp、高对比度（spec 5.6）。 */
object ElderTheme {
    const val MIN_TOUCH_DP = 48
    const val BODY_SP = 26f
    const val TITLE_SP = 34f

    fun dpToPx(context: Context, dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}