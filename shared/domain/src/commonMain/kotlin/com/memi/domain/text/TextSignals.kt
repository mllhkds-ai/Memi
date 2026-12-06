package com.memi.domain.text

/**
 * 端侧无分词器的轻量文本信号：字符 bigram 交集。
 * 足够支撑 P0 的关键词召回与去重，后续可替换为 embedding。
 */
object TextSignals {
    private val noise = setOf(
        "的", "了", "是", "我", "你", "他", "她", "它", "在", "有", "和", "就",
        "都", "也", "很", "吗", "呢", "吧", "啊", "呀", "嘛", "哦", "嗯",
        "the", "a", "an", "is", "are", "to", "of", "and", "in", "i", "you",
    )

    fun normalize(text: String): String = buildString {
        text.lowercase().forEach { ch -> if (ch.isLetterOrDigit()) append(ch) }
    }

    fun bigrams(text: String): Set<String> {
        val normalized = normalize(text)
        if (normalized.length < 2) return emptySet()
        return (0..normalized.length - 2)
            .map { normalized.substring(it, it + 2) }
            .filterNot { it in noise }
            .toSet()
    }

    fun similarity(a: String, b: String): Float {
        val setA = bigrams(a)
        val setB = bigrams(b)
        if (setA.isEmpty() || setB.isEmpty()) return 0f
        val intersection = setA.count { it in setB }
        val union = setA.size + setB.size - intersection
        if (union == 0) return 0f
        return intersection.toFloat() / union
    }

    fun compact(text: String, maxChars: Int): String {
        val trimmed = text.trim().replace(Regex("\\s+"), " ")
        if (trimmed.length <= maxChars) return trimmed
        val cut = trimmed.take(maxChars)
        val boundary = cut.lastIndexOfAny(charArrayOf('。', '！', '？', '；', '.', '!', '?', ';'))
        return if (boundary > 0 && boundary >= maxChars / 3) cut.take(boundary + 1) else "$cut…"
    }
}
