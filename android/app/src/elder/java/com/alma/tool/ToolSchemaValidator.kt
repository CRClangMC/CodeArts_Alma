package com.alma.tool

import com.google.gson.JsonObject

/**
 * 执行前按 schema 校验参数：缺参/类型错/枚举越界即拒绝，返回适老追问话术
 * （spec 5.8.3-3、5.11-6）。
 */
object ToolSchemaValidator {

    data class Outcome(val valid: Boolean, val message: String? = null)

    fun validate(spec: ToolSpec, args: JsonObject): Outcome {
        // 1) 必填缺失
        val missing = spec.params.filter { p ->
            p.required && (!args.has(p.name) || args.get(p.name).isJsonNull)
        }
        if (missing.isNotEmpty()) {
            return Outcome(false, "您想${spec.askHint}呀？")
        }
        // 2) 类型/枚举
        for (p in spec.params) {
            if (!args.has(p.name) || args.get(p.name).isJsonNull) continue
            val el = args.get(p.name)
            val typeOk = when (p.type) {
                "string" -> el.isJsonPrimitive && el.asJsonPrimitive.isString
                "integer", "number" -> el.isJsonPrimitive && el.asJsonPrimitive.isNumber
                "boolean" -> el.isJsonPrimitive && el.asJsonPrimitive.isBoolean
                "array" -> el.isJsonArray
                "object" -> el.isJsonObject
                else -> true
            }
            if (!typeOk) {
                return Outcome(false, "没太听明白，您再说一次好吗？")
            }
            if (p.enumValues != null && el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                if (el.asString !in p.enumValues) {
                    return Outcome(false, "没太听明白，您再说一次好吗？")
                }
            }
        }
        return Outcome(true)
    }
}