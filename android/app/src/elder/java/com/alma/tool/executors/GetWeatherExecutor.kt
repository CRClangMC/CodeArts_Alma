package com.alma.tool.executors

import com.alma.data.model.WeatherRequest
import com.alma.data.remote.AlmaApiService
import com.alma.tool.ToolExecutionResult
import com.alma.tool.ToolExecutor
import com.alma.tool.fail
import com.alma.tool.ok
import com.google.gson.JsonObject

/** 天气：调后端 MCP 天气接口，返回适老口语；缺地点追问（spec 5.4.3）。 */
class GetWeatherExecutor(private val api: AlmaApiService) : ToolExecutor {

    override suspend fun execute(args: JsonObject): ToolExecutionResult {
        val location = args.get("location")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        if (location.isNullOrEmpty()) {
            return fail("您想查哪个城市的天气呀？")
        }
        return try {
            val reply = api.weather(WeatherRequest(location)).data
                ?: return fail("这会儿查不到天气，您过会儿再问我好吗？")
            ok(reply.speechText)
        } catch (e: Exception) {
            fail("天气暂时查不到，您过会儿再问我好吗？")
        }
    }
}