package com.alma.tool.executors

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/** 手电筒：CameraManager.setTorchMode（无需权限）。 */
class ToggleFlashlightExecutor(private val context: Context) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val on = args.get("on")?.takeIf { it.isJsonPrimitive }?.asBoolean
            ?: return fail("您要开灯还是关灯呀？")
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return fail("这个手机好像没有手电筒")
            manager.setTorchMode(cameraId, on)
            ok(if (on) "手电筒给您打开了" else "手电筒关上了")
        } catch (e: Exception) {
            fail("手电筒没能打开，您再试一次好吗？")
        }
    }
}