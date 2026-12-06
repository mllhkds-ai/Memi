package com.memi.agent.goal

import com.memi.domain.model.GoalCandidate
import com.memi.domain.model.GoalSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

internal object GoalExtractionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): List<GoalCandidate> {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val items = runCatching {
            when (val root = json.parseToJsonElement(cleaned)) {
                is JsonObject -> root["items"]?.jsonArray
                is JsonArray -> root
                else -> null
            }
        }.getOrNull() ?: return emptyList()

        return items.mapNotNull { it.toCandidate() }.take(MAX_ITEMS)
    }

    private fun JsonElement.toCandidate(): GoalCandidate? {
        if (this !is JsonObject) return null
        val title = str("title")?.trim()?.take(20) ?: return null
        if (title.isEmpty()) return null
        val source = when (str("source")?.lowercase()) {
            "self" -> GoalSource.SELF
            else -> GoalSource.PROMISE
        }
        val dueHint = str("dueHint")?.trim()?.take(30)?.takeIf { it.isNotEmpty() }
        val note = str("note")?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
        return GoalCandidate(title, source, dueHint, note)
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.runCatching { jsonPrimitive.contentOrNull }?.getOrNull()

    private const val MAX_ITEMS = 5
}
