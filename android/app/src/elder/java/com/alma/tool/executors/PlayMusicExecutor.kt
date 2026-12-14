package com.alma.tool.executors

import android.content.Context
import android.media.MediaPlayer
import android.media.RingtoneManager
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/**
 * 音乐播放：MediaPlayer 播放/暂停（play/pause/next）。
 * 当前无内置曲库，play/next 播放系统提示音占位；接入真实曲库属 [DEV] 待办，接口已就绪。
 */
class PlayMusicExecutor(private val context: Context) : ToolExecutor {

    private var player: MediaPlayer? = null

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val action = args.get("action")?.takeIf { it.isJsonPrimitive }?.asString ?: "play"
        return when (action) {
            "pause" -> {
                player?.let { if (it.isPlaying) it.pause() }
                ok("好，音乐先停一停")
            }
            else -> play()
        }
    }

    private fun play(): ToolExecutionResult {
        return try {
            release()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val p = MediaPlayer().apply {
                setDataSource(context, uri)
                prepare()
                start()
            }
            player = p
            ok("给您放着呢，听着舒坦些")
        } catch (e: Exception) {
            fail("这会儿放不了音乐，您再试一次好吗？")
        }
    }

    private fun release() {
        try {
            player?.release()
        } catch (_: Exception) {
            // 释放幂等，忽略
        }
        player = null
    }
}