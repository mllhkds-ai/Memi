package com.memi.agent.intention

import com.memi.domain.model.IntentionCandidate
import com.memi.domain.model.IntentionExtraction
import com.memi.domain.model.IntentionKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * LLM 输出容错解析：剥掉 markdown 代码块，接受 items 或直接数组。
 * 任何异常都退化为「无抽取」，绝不把脏数据写进画像。
 */
internal object IntentionExtractionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): IntentionExtraction {
        val cleaned = stripFence(raw)
        val items = runCatching {
            val root = json.parseToJsonElement(cleaned)
            when (root) {
                is JsonObject -> root["items"]?.jsonArray
                is JsonArray -> root
                else -> null
            }
        }.getOrNull() ?: return IntentionExtraction()

        val candidates = mutableListOf<IntentionCandidate>()
        val contradictions = mutableListOf<IntentionCandidate>()
        items.forEach { element ->
            val candidate = element.toCandidate() ?: return@forEach
            if (candidate.contradictsSubject.isNullOrBlank()) {
                candidates += candidate
            } else {
                contradictions += candidate
            }
        }
        return IntentionExtraction(candidates, contradictions)
    }

    private fun JsonElement.toCandidate(): IntentionCandidate? {
        if (this !is JsonObject) return null
        val type = str("type") ?: str("kind") ?: return null
        val kind = when (type.lowercase()) {
            "preference" -> IntentionKind.PREFERENCE
            "routine" -> IntentionKind.ROUTINE
            "explicit" -> IntentionKind.EXPLICIT
            else -> return null
        }
        val subject = str("subject")?.trim()?.take(8) ?: return null
        val statement = str("statement")?.trim()?.take(30) ?: return null
        if (subject.isEmpty() || statement.isEmpty()) return null
        val contexts = this["contexts"]?.runCatching { jsonArray }
            ?.getOrNull()
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.take(8) }
            ?.filter { it.isNotEmpty() }
            ?.take(3)
            ?: emptyList()
        val confidence = (this["confidence"]?.runCatching { jsonPrimitive.content.toFloatOrNull() }?.getOrNull())
            ?.coerceIn(0.1f, 0.8f) ?: 0.6f
        return IntentionCandidate(
            kind = kind,
            subject = subject,
            statement = statement,
            contexts = contexts,
            confidence = confidence,
            contradictsSubject = str("contradicts")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.runCatching { jsonPrimitive.contentOrNull }?.getOrNull()

    private fun stripFence(raw: String): String = raw.trim()
        .removePrefix("```json")
        .removePrefix("```JSON")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
}
