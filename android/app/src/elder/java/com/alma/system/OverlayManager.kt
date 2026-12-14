package com.alma.system

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 全局悬浮窗（spec 5.12-6/7/8）：SYSTEM_ALERT_WINDOW 全屏大字高对比提醒，
 * App 在后台亦可弹出；权限缺失返回 false，由调用方降级为通知/应用内提示。
 *
 * 倒计时由 [show] 的 timeoutMillis 驱动（到点隐藏并回调 onTimeout）；
 * 也可用 [updateMessage] 逐秒刷新文案，二者不要同时使用以免重复触发。
 */
class OverlayManager(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var messageView: TextView? = null
    private var timeoutRunnable: Runnable? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    /**
     * 显示全屏提醒。
     * @param actionLabel 取消/我没事按钮文案，空则不显示按钮。
     * @param timeoutMillis 非空则到点自动隐藏并回调 onTimeout。
     */
    fun show(
        title: String,
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        onTimeout: (() -> Unit)? = null,
        timeoutMillis: Long? = null
    ): Boolean {
        if (!canDrawOverlays()) return false
        hide()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#E6000000"))
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 34f
            gravity = Gravity.CENTER
        })
        val body = TextView(context).apply {
            text = message
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 32)
        }
        messageView = body
        layout.addView(body)
        if (actionLabel != null) {
            layout.addView(Button(context).apply {
                text = actionLabel
                textSize = 24f
                setOnClickListener {
                    hide()
                    onAction?.invoke()
                }
            })
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        return try {
            windowManager.addView(layout, params)
            root = layout
            if (timeoutMillis != null && onTimeout != null) {
                val runnable = Runnable {
                    timeoutRunnable = null
                    hide()
                    onTimeout.invoke()
                }
                timeoutRunnable = runnable
                handler.postDelayed(runnable, timeoutMillis)
            }
            true
        } catch (e: Exception) {
            root = null
            messageView = null
            false
        }
    }

    /** 刷新正文（倒计时逐秒更新）。 */
    fun updateMessage(message: String) {
        messageView?.text = message
    }

    fun hide() {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        root?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
                // 已被系统移除
            }
        }
        root = null
        messageView = null
    }
}