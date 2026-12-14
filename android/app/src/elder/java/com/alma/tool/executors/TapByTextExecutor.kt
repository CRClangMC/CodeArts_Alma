package com.alma.tool.executors

import android.content.Context
import com.alma.system.VisionTapService
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/**
 * 通用「帮我点击」：按文字命中屏幕上的按钮并点一下（敏感动作，需老人确认后执行）。
 *
 * 能力来源为无障碍服务，未开启则温和拒绝，绝不尝试绕过系统授权。
 */
class TapByTextExecutor(private val context: Context) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val text = args.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        if (text.isNullOrEmpty()) return fail("您想点哪个呀？")
        val service = VisionTapService.instance
            ?: return fail("还没开启「屏幕读取」能力，您让家人帮您在设置里开一下好吗？")
        return if (service.tapByText(text)) {
            ok("已经帮您点「$text」")
        } else {
            fail("「$text」没找着或者点不动，您自己点一下好吗？")
        }
    }
}