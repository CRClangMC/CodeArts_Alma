package com.alma.tool.executors

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/** 一键联系家人：READ_CONTACTS 查号 → 确认后 ACTION_CALL（无权限降级 DIAL）。 */
class CallFamilyExecutor(private val context: Context) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val member = args.get("member")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return fail("您想给哪位家人打电话呀？")
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return fail("还没允许我看通讯录，您让家人帮忙开一下好吗？")
        }
        val number = lookupNumber(member)
            ?: return fail("通讯录里没找到$member，您再说一遍名字好吗？")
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
            ok("正在帮您给$member 打电话")
        } catch (e: Exception) {
            fail("电话没能拨出去，您让家人帮您打好吗？")
        }
    }

    private fun lookupNumber(member: String): String? {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        return try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                arrayOf("%$member%"),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(1) else null
            }
        } catch (_: SecurityException) {
            null
        }
    }
}