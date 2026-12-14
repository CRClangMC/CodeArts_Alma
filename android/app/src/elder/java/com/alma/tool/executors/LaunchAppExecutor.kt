package com.alma.tool.executors

import android.content.Context
import android.content.Intent
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/**
 * 打开手机应用：按包名白名单跳转，禁止任意 Intent。
 *
 * Android 11+ 的包可见性要求 Manifest `<queries>` 声明目标包，否则
 * `getLaunchIntentForPackage` 恒为 null —— 这是「打开微信没反应」的根因之一。
 */
class LaunchAppExecutor(private val context: Context) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val raw = args.get("app")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (raw.isEmpty()) return fail("您想打开哪个应用呀？")
        val packageName = resolvePackage(raw)
            ?: return fail("我这儿没找到「$raw」，您看看手机上装了吗？")
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return fail("「$raw」暂时打不开，您自己在手机桌面点一下吧")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ok("好，给您打开$raw 了")
        } catch (e: Exception) {
            fail("「$raw」暂时打不开，您自己在手机桌面点一下吧")
        }
    }

    /** 精确匹配优先，其次包含匹配（用户可能说「帮我打开微信」）。 */
    private fun resolvePackage(text: String): String? {
        APP_WHITELIST[text]?.let { return it }
        return APP_WHITELIST.entries.firstOrNull { text.contains(it.key) }?.value
    }

    companion object {
        /** 包名白名单：只允许跳转这些常见应用。 */
        private val APP_WHITELIST = mapOf(
            "微信" to "com.tencent.mm",
            "支付宝" to "com.eg.android.AlipayGphone",
            "设置" to "com.android.settings",
            "时钟" to "com.android.deskclock",
            "相机" to "com.android.camera",
            "电话" to "com.android.dialer"
        )
    }
}