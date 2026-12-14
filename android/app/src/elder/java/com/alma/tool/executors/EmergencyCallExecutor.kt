package com.alma.tool.executors

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.ok
import com.google.gson.JsonObject

/** 紧急呼叫：确认后 ACTION_CALL；无 CALL_PHONE 权限降级 ACTION_DIAL（spec 5.11-5）。 */
class EmergencyCallExecutor(private val context: Context) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val number = args.get("number")?.takeIf { it.isJsonPrimitive }?.asString
            ?: args.get("contact")?.takeIf { it.isJsonPrimitive }?.asString
            ?: EMERGENCY_NUMBER
        return call(number)
    }

    private fun call(number: String): ToolExecutionResult {
        val canCall = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val action = if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(number)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (canCall) ok("正在帮您拨打 $number") else ok("帮您把 $number 拨号盘打开了，您按一下拨打")
        } catch (e: Exception) {
            com.alma.tool.fail("电话没能拨出去，您让家人帮您打好吗？")
        }
    }

    companion object {
        private const val EMERGENCY_NUMBER = "120"
    }
}