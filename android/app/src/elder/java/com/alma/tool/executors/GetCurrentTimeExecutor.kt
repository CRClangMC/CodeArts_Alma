package com.alma.tool.executors

import com.alma.data.model.TimeRequest
import com.alma.data.remote.AlmaApiService
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.ok
import com.google.gson.JsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 时间查询：优先走后端生活时间接口，失败/空结果回退设备本地时间（spec 5.4.3）。 */
class GetCurrentTimeExecutor(private val api: AlmaApiService) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        return try {
            val speech = api.currentTime(TimeRequest()).data?.speechText?.trim()
            if (speech.isNullOrEmpty()) ok(localTimeSpeech()) else ok(speech)
        } catch (e: Exception) {
            ok(localTimeSpeech())
        }
    }

    private fun localTimeSpeech(): String {
        val now = LocalDateTime.now()
        val weekday = WEEKDAYS[now.dayOfWeek.value - 1]
        return "现在是${now.format(DATE_FMT)} ${now.hour}点${now.minute}分，$weekday。"
    }

    companion object {
        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年MM月dd日")
        private val WEEKDAYS = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    }
}