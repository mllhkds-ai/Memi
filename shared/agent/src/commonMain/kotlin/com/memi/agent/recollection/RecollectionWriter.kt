package com.memi.agent.recollection

import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageRole
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.Recollection
import com.memi.domain.model.TimeProvider
import com.memi.domain.model.userFacingContent
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.text.TextSignals
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 把"还没被回忆过"的那段对话重新读一遍，整理成一段可回看的经历。
 *
 * 与巩固的区别：巩固关心"留下哪些事实"，回忆关心"这段日子发生了什么、
 * 她因此更明白了什么"。整理完成后会写一条自传层记忆，让过去参与以后的理解。
 */
class RecollectionWriter(
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val recollectionRepository: RecollectionRepository,
    private val languageModel: LanguageModel,
    private val time: TimeProvider,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val personaRepository: PersonaRepository? = null,
) {

    suspend fun generate(force: Boolean = false): Recollection? {
        val lastEnd = runCatching { recollectionRepository.latestPeriodEnd() }.getOrNull() ?: 0L
        val messages = runCatching { conversationRepository.messagesSince(lastEnd) }
            .getOrDefault(emptyList())
            .filter { it.createdAt > lastEnd && it.role != MessageRole.SYSTEM }
        if (messages.isEmpty()) return null
        if (!force && messages.size < MIN_MESSAGES) return null
        // 手动整理也要有一点内容，避免一句话就被"回忆"一次。
        if (force && messages.size < 2) return null

        val periodStart = messages.first().createdAt
        val periodEnd = messages.last().createdAt
        val personaName = runCatching { personaRepository?.core()?.name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: PersonaDraft.DEFAULT_NAME
        val transcript = messages.takeLast(MAX_MESSAGES).joinToString("\n") { message ->
            val speaker = if (message.role == MessageRole.USER) "用户" else personaName
            "$speaker：${message.content}"
        }

        val remote = if (languageModel.isConfigured) {
            runCatching {
                languageModel.complete(prompt(transcript), temperature = 0.65f)
            }.getOrNull()?.let { parse(it) }
        } else {
            null
        }
        val draft = remote?.takeIf { it.title.isNotBlank() && it.summary.isNotBlank() }
            ?: localDraft(messages)

        val recollection = Recollection(
            id = Ids.newId("rec"),
            title = draft.title.trim().take(24),
            summary = draft.summary.trim().take(220),
            highlights = draft.highlights
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(4),
            periodStart = periodStart,
            periodEnd = periodEnd,
            messageCount = messages.size,
            createdAt = time.nowMillis(),
        )
        recollectionRepository.insert(recollection)
        absorb(recollection, draft.importance.coerceIn(0.5f, 0.95f))
        return recollection
    }

    /** 整理本身就是吸收：把这段叙述写进自传层，以后能被召回。 */
    private suspend fun absorb(recollection: Recollection, importance: Float) {
        val now = time.nowMillis()
        val content = buildString {
            append(recollection.title)
            append("：")
            append(recollection.summary)
            if (recollection.highlights.isNotEmpty()) {
                append("（")
                append(recollection.highlights.joinToString("；"))
                append("）")
            }
        }
        runCatching {
            memoryRepository.insert(
                MemoryItem(
                    id = Ids.newId("mem"),
                    layer = MemoryLayer.AUTOBIOGRAPHICAL,
                    category = MemoryCategory.SUMMARY,
                    content = content.take(240),
                    keywords = TextSignals.bigrams(content).take(16).toList(),
                    importance = importance,
                    emotionalValence = 0.25f,
                    createdAt = now,
                    lastAccessedAt = now,
                    ttlAt = null,
                ),
            )
        }
    }

    private fun prompt(transcript: String): LlmPrompt = LlmPrompt(
        system = SYSTEM_PROMPT,
        messages = listOf(LlmMessage(role = "user", content = transcript)),
        label = "recollection",
    )

    private fun parse(raw: String): RecollectionDraft? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            json.decodeFromString<RecollectionDraft>(raw.substring(start, end + 1))
        }.getOrNull()
    }

    private suspend fun localDraft(messages: List<com.memi.domain.model.ChatMessage>): RecollectionDraft {
        val start = messages.first().createdAt
        val end = messages.last().createdAt
        val memories = runCatching {
            memoryRepository.all().filter {
                it.category != MemoryCategory.SUMMARY && it.createdAt in start..end
            }
        }.getOrDefault(emptyList())

        val highlights = memories
            .sortedByDescending { it.importance }
            .take(3)
            .map { TextSignals.compact(it.userFacingContent(), 20) }

        val userTurns = messages.count { it.role == MessageRole.USER }
        val summary = buildString {
            if (highlights.isEmpty()) {
                append("这段时间我们聊了 $userTurns 次，大多是很平常的小事。")
                append("没有惊天动地的情节，但你说过的，我都收着了。")
            } else {
                append("这段时间我们聊了 $userTurns 次。")
                append("让我记住的是：${highlights.joinToString("；")}。")
                append("这些事拼在一起，就是你最近的样子。")
            }
        }
        val title = memories.maxByOrNull { it.importance }
            ?.let { "关于${TextSignals.compact(it.userFacingContent(), 8)}的日子" }
            ?: "一段安静的日子"
        return RecollectionDraft(
            title = title,
            summary = summary,
            highlights = highlights,
            // 本地兜底没有模型判断，取这段里最重要那件事的分量，稍降一点。
            importance = ((memories.maxOfOrNull { it.importance } ?: 0.7f) - 0.05f).coerceAtLeast(0.5f),
        )
    }

    @Serializable
    private data class RecollectionDraft(
        val title: String = "",
        val summary: String = "",
        val highlights: List<String> = emptyList(),
        /** 这段日子有多重；模型没给就按「值得记住的普通日子」处理。 */
        val importance: Float = DEFAULT_IMPORTANCE,
    )

    private companion object {
        /**
         * 至少这么多条消息才值得整理成一段回忆。
         *
         * 原来是 6 条，等于每两三轮回就调一次模型写回忆，既贵又碎：
         * 「一起经历」应该是隔几天回头看的那一段，不是聊天记录的分页。
         */
        const val MIN_MESSAGES = 14
        const val MAX_MESSAGES = 60

        /** 模型没给分量时的默认值：值得留下，但不算人生大事。 */
        const val DEFAULT_IMPORTANCE = 0.78f

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        const val SYSTEM_PROMPT = """
你在把一段和用户的共同经历整理成"回忆"。只依据对话内容，不编造没有发生的事。

只输出一个 JSON 对象，不要任何解释或代码块标记：
{"title":"6-16字的标题","summary":"80-140字","highlights":["片段1","片段2"],"importance":0.75}

要求：
- title 具体、有画面感，不要"日常对话""聊天记录"这类空话。
- summary 用第二人称"你"来写，像她在心里回想这段日子：发生了什么、她当时的感觉、她因此更明白了什么。不要罗列，不要总结成条目。
- highlights 2-4 条，每条不超过 20 字，是具体的小事或你说过的话。
- importance 取 0~1：0.6 是过得还不错的普通日子，0.8 是有变化或很难的一段，0.9 以上给人生大事。
- 语气温柔、松弛，不说教，不用"根据对话内容"之类的转述腔。
"""
    }
}
