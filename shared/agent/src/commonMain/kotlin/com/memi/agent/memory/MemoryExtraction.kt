package com.memi.agent.memory

import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryLayer
import com.memi.domain.text.TextSignals

/**
 * 从一段对话里抽出来的一条「值得记住的小事」。
 *
 * [importance] 和 [emotionalValence] 由模型给，不再是写死的常量：
 * 「你妈下周做手术」和「你说今天有点困」不该是同一个分量。
 */
data class ExtractedMemory(
    val content: String,
    val layer: MemoryLayer,
    val category: MemoryCategory,
    val keywords: Set<String>,
    val importance: Float,
    val emotionalValence: Float = 0f,
)

/** 一次整理的全部产出：一段「最近的你」，加上若干条小事。 */
data class MemoryExtraction(
    val digest: String? = null,
    val digestImportance: Float = 0.5f,
    val digestValence: Float = 0f,
    val memories: List<ExtractedMemory> = emptyList(),
    /** 用户在对话里明确给她的称呼；没提到就是 null。 */
    val nickname: String? = null,
)

/**
 * 解析整理模型的 JSON 输出。
 *
 * 模型偶尔会把 JSON 包在代码块里，或者在前后多说一句话，
 * 所以先截首尾大括号再解析，失败就返回空结果由调用方走本地兜底——
 * 宁可这一次少记两件，也不要让一次 JSON 语法错误把整轮整理废掉。
 */
object MemoryExtractionParser {

    fun parse(raw: String): MemoryExtraction? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val body = raw.substring(start, end + 1)
        val root = runCatching { MiniJson.parseObject(body) }.getOrNull() ?: return null

        val digest = (root["digest"] as? String)
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "无" && it != "没有" }
            ?.let { TextSignals.compact(it, MAX_DIGEST_CHARS) }

        val memories = (root["memories"] as? List<*>)
            .orEmpty()
            .mapNotNull { it as? Map<*, *> }
            .mapNotNull { entry ->
                val text = (entry["text"] as? String)?.trim()
                    ?.takeIf { it.length >= 3 }
                    ?: return@mapNotNull null
                // 括号里的语气说明、引号、列表符号都清掉，落库的应该是干净的一句话。
                val clean = text.trim('"', '\'', ' ', '。')
                if (clean.length < 3) return@mapNotNull null
                val kind = (entry["kind"] as? String)?.lowercase().orEmpty()
                val (layer, category) = kind.toLayerAndCategory()
                ExtractedMemory(
                    content = clean.take(MAX_MEMORY_CHARS),
                    layer = layer,
                    category = category,
                    keywords = TextSignals.bigrams(clean).take(12).toSet(),
                    importance = (entry["importance"] as? Number)?.toFloat()?.coerceIn(0.05f, 0.98f)
                        ?: DEFAULT_IMPORTANCE,
                    emotionalValence = (entry["valence"] as? Number)?.toFloat()?.coerceIn(-1f, 1f) ?: 0f,
                )
            }
            .distinctBy { TextSignals.normalize(it.content) }
            .take(MAX_MEMORIES_PER_ROUND)

        val nickname = (root["nickname"] as? String)
            ?.trim()
            ?.takeIf { it.isNotBlank() && it.length <= 6 && it !in NICKNAME_BLOCKLIST }

        if (digest == null && memories.isEmpty() && nickname == null) return null
        return MemoryExtraction(
            digest = digest,
            digestImportance = (root["importance"] as? Number)?.toFloat()?.coerceIn(0.1f, 0.95f)
                ?: DEFAULT_DIGEST_IMPORTANCE,
            digestValence = (root["valence"] as? Number)?.toFloat()?.coerceIn(-1f, 1f) ?: 0f,
            memories = memories,
            nickname = nickname,
        )
    }

    private fun String.toLayerAndCategory(): Pair<MemoryLayer, MemoryCategory> = when (this) {
        "fact", "identity", "事实" -> MemoryLayer.SEMANTIC to MemoryCategory.FACT
        "preference", "like", "偏好" -> MemoryLayer.SEMANTIC to MemoryCategory.PREFERENCE
        "promise", "约定" -> MemoryLayer.RELATIONSHIP to MemoryCategory.PROMISE
        "emotion", "情绪" -> MemoryLayer.EPISODIC to MemoryCategory.EMOTION
        "event", "事件" -> MemoryLayer.EPISODIC to MemoryCategory.EVENT
        else -> MemoryLayer.SEMANTIC to MemoryCategory.FACT
    }

    private const val MAX_MEMORIES_PER_ROUND = 6
    private const val MAX_MEMORY_CHARS = 80
    private const val MAX_DIGEST_CHARS = 200
    private const val DEFAULT_IMPORTANCE = 0.6f
    private const val DEFAULT_DIGEST_IMPORTANCE = 0.55f

    /** 这些词当称呼很怪，多半是模型把「AI」「助手」之类的泛称塞进来了。 */
    private val NICKNAME_BLOCKLIST = setOf("助手", "AI", "ai", "模型", "机器人", "用户", "对方")
}

/**
 * 够用就好的 JSON 解析：只支持整理 Prompt 约定出来的那种结构。
 *
 * 为什么不用 kotlinx.serialization 的多态 DTO：模型给的 kind 是自由字符串，
 * 字段还可能缺，用严格反序列化会因为一个字段类型不对把整轮结果丢掉。
 * 这里只关心「字符串、数字、布尔、数组、对象」五种，解析失败一律当 null。
 */
internal object MiniJson {

    fun parseObject(text: String): Map<String, Any?>? {
        val reader = Reader(text)
        val value = reader.readValue() as? Map<*, *> ?: return null
        @Suppress("UNCHECKED_CAST")
        return value.entries.associate { (k, v) -> k.toString() to v }
    }

    private class Reader(private val text: String) {
        private var index = 0

        fun readValue(): Any? {
            skipWhitespace()
            if (index >= text.length) return null
            return when (val ch = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readLiteral()
                'n' -> readNull()
                else -> if (ch == '-' || ch.isDigit()) readNumber() else null
            }
        }

        private fun readObject(): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            index++ // {
            skipWhitespace()
            if (peek() == '}') { index++; return result }
            while (index < text.length) {
                skipWhitespace()
                if (peek() != '"') return result
                val key = readString() ?: return result
                skipWhitespace()
                if (peek() == ':') index++
                result[key] = readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> { index++; return result }
                    else -> return result
                }
            }
            return result
        }

        private fun readArray(): List<Any?> {
            val result = mutableListOf<Any?>()
            index++ // [
            skipWhitespace()
            if (peek() == ']') { index++; return result }
            while (index < text.length) {
                result += readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> { index++; return result }
                    else -> return result
                }
            }
            return result
        }

        private fun readString(): String? {
            if (peek() != '"') return null
            index++
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (index >= text.length) return sb.toString()
                        when (val escaped = text[index++]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (index + 4 <= text.length) {
                                    val code = text.substring(index, index + 4).toIntOrNull(16)
                                    if (code != null) {
                                        sb.append(code.toChar())
                                        index += 4
                                    }
                                }
                            }
                            else -> sb.append(escaped)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun readNumber(): Double? {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] in ".eE+-")) index++
            return text.substring(start, index).toDoubleOrNull()
        }

        private fun readLiteral(): Any? = when {
            text.startsWith("true", index) -> { index += 4; true }
            text.startsWith("false", index) -> { index += 5; false }
            else -> { index++; null }
        }

        private fun readNull(): Any? {
            if (text.startsWith("null", index)) index += 4
            return null
        }

        private fun peek(): Char? = text.getOrNull(index)

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }
    }
}
