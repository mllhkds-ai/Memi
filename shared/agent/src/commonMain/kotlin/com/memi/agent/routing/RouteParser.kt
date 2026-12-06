package com.memi.agent.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 分类器输出的结构化结果。模型只会返回 JSON，解析失败一律视为「没结论」，
 * 由上层回落到规则路径，绝不猜测。
 */
data class RawRoute(
    val intent: String?,
    val confidence: Float,
    val skillIds: List<String>,
    val toolId: String?,
    val timerTimeExpr: String?,
    val label: String?,
    val reason: String?,
)

object RouteParser {

    fun parse(raw: String): RawRoute? {
        val json = extractJsonObject(raw) ?: return null
        val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null

        val intent = obj.string("intent")?.uppercase()
        val confidence = obj.number("confidence") ?: 0f
        val skills = (obj["skills"] as? JsonArray)
            .orEmpty()
            .mapNotNull { element -> (element as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }
        val toolObject = obj["tool"] as? JsonObject
        // 容忍模型把 tool 写成纯字符串的情况。
        val toolId = toolObject?.string("name")
            ?: obj.string("tool")
            ?: toolObject?.string("tool")
        val timerTimeExpr = toolObject?.string("time_expr")
            ?: toolObject?.string("timeExpr")
            ?: obj.string("time_expr")
            ?: obj.string("timeExpr")
        val label = toolObject?.string("label") ?: obj.string("label")
        val reason = obj.string("reason")

        return RawRoute(
            intent = intent,
            confidence = confidence.coerceIn(0f, 1f),
            skillIds = skills,
            toolId = toolId,
            timerTimeExpr = timerTimeExpr,
            label = label,
            reason = reason,
        )
    }

    /**
     * 模型经常把 JSON 包在 ```json 代码块里，或者前后带一句解释。
     * 这里取第一个 `{` 到最后一个 `}`，再交给 JSON 解析器。
     */
    private fun extractJsonObject(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.number(key: String): Float? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toFloatOrNull()

    private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
}
