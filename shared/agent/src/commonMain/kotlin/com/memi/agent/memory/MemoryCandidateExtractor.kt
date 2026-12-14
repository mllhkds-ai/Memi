package com.memi.agent.memory

import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.PersonaDraft
import com.memi.domain.text.TextSignals

/**
 * 从用户原话里提取值得记住的小事。
 * P0 用有限的正则模板，宁可漏记也不乱记；P1 再交给端侧小模型抽取。
 */
class MemoryCandidateExtractor {
    private val rules: List<Rule> = listOf(
        Rule(
            Regex("(?:我叫|我的名字是|叫我)([\\u4e00-\\u9fa5A-Za-z0-9_]{1,12})"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.FACT,
            0.9f,
        ) { m, _ -> "用户叫${m.groupValues[1]}" },
        Rule(
            Regex("我喜欢([^。！？!?，,]{1,24})"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.PREFERENCE,
            0.72f,
        ) { m, _ -> "用户喜欢${m.groupValues[1].trim()}" },
        Rule(
            Regex("(?:我不喜欢|我讨厌)([^。！？!?，,]{1,24})"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.PREFERENCE,
            0.7f,
        ) { m, _ -> "用户不喜欢${m.groupValues[1].trim()}" },
        Rule(
            Regex("[，,]喜欢([^。！？!?，,]{1,24})"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.PREFERENCE,
            0.7f,
        ) { m, _ -> "用户喜欢${m.groupValues[1].trim()}" },
        Rule(
            Regex("我(?:是一名|是个|是一位)([^。！？!?，,]{2,24})"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.FACT,
            0.68f,
        ) { m, _ -> "用户是${m.groupValues[1].trim()}" },
        Rule(
            Regex("我(?:住在|在)([^。！？!?，,]{2,16})(?:工作|上班|读书|上学)"),
            MemoryLayer.SEMANTIC,
            MemoryCategory.FACT,
            0.64f,
        ) { m, _ -> "用户在${m.groupValues[1].trim()}工作或学习" },
        Rule(
            Regex("(?:我明天|我下周|下个月|我计划|我打算)([^。！？!?]{2,24})"),
            MemoryLayer.EPISODIC,
            MemoryCategory.EVENT,
            0.6f,
        ) { m, _ -> "用户计划${m.groupValues[1].trim()}" },
        Rule(
            Regex("(?:说好了|约定|我答应你|我答应|答应你)([^。！？!?]{2,24})"),
            MemoryLayer.RELATIONSHIP,
            MemoryCategory.PROMISE,
            0.8f,
        ) { m, personaName -> "用户和${personaName}约定${m.groupValues[1].trim()}" },
    )

    fun extract(text: String, personaName: String = PersonaDraft.DEFAULT_NAME): List<ExtractedMemory> {
        if (text.isBlank()) return emptyList()
        val results = LinkedHashMap<String, ExtractedMemory>()
        for (rule in rules) {
            val match = rule.pattern.find(text) ?: continue
            val captured = match.groupValues.drop(1).map { it.trim() }
            if (captured.any { it in QUESTION_WORDS || it.endsWith("吗") }) continue
            val content = rule.compose(match, personaName).trim()
            if (content.length < 4) continue
            results[TextSignals.normalize(content)] = ExtractedMemory(
                content = content,
                layer = rule.layer,
                category = rule.category,
                keywords = TextSignals.bigrams(content).take(12).toSet(),
                importance = rule.importance,
            )
            if (results.size >= MAX_PER_MESSAGE) break
        }
        return results.values.toList()
    }

    private data class Rule(
        val pattern: Regex,
        val layer: MemoryLayer,
        val category: MemoryCategory,
        val importance: Float,
        val compose: (MatchResult, String) -> String,
    )

    private companion object {
        const val MAX_PER_MESSAGE = 2
        val QUESTION_WORDS = setOf("什么", "谁", "啥", "哪里", "哪儿", "哪个", "多少", "怎么", "为什么")
    }
}
