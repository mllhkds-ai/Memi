package com.memi.agent.memory

import com.memi.agent.generation.PromptBuilder
import com.memi.agent.goal.GoalMiner
import com.memi.agent.intention.IntentionMiner
import com.memi.domain.agent.ConsolidationOutcome
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.text.TextSignals
import com.memi.agent.support.attempt
import com.memi.agent.reminder.ReminderSlotParser

/**
 * 用户不在看屏幕的时候，她把这段对话重新想一遍。
 *
 * 一次整理做四件事：
 * 1. 重写「最近的你」——同一个会话只有一条，越聊越准，不会一轮一条地堆；
 * 2. 抽出值得留的小事，交给 [MemoryWriter] 并进已有认知（重复的会变牢，不会重复建）；
 * 3. 顺手更新偏好/惯例画像与承诺账本；
 * 4. 每天最多一次的记忆衰减，让很久没被提起的事慢慢淡下去。
 *
 * 这里不再产出「这次新增了 N 条记忆」这类给用户看的提示——整理是后台的事，
 * 用户应该是在某天忽然发现「她居然记得」，而不是当场收到一条系统通知。
 */
class SessionConsolidator(
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val languageModel: LanguageModel,
    private val promptBuilder: PromptBuilder,
    private val extractor: MemoryCandidateExtractor,
    private val memoryWriter: MemoryWriter,
    private val time: TimeProvider,
    private val intentionMiner: IntentionMiner? = null,
    private val goalMiner: GoalMiner? = null,
    private val personaRepository: PersonaRepository? = null,
    private val decay: MemoryDecay? = null,
) {

    suspend fun consolidate(sessionId: String): ConsolidationOutcome {
        val pending = runCatching { conversationRepository.pendingMessages(sessionId) }
            .getOrDefault(emptyList())
        if (pending.isEmpty()) {
            return ConsolidationOutcome(createdMemories = 0, summarizedMessages = 0, summary = null)
        }

        val now = time.nowMillis()
        // 用户在引导页可以改昵称，摘要里的自称与对话转写必须跟着走。
        val personaName = runCatching { personaRepository?.core()?.name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: PersonaDraft.DEFAULT_NAME
        val transcript = pending.mapNotNull { message ->
            val text = MessageProjection.transcript(message)
            if (text.isBlank()) return@mapNotNull null
            val speaker = if (message.role == MessageRole.USER) "用户" else personaName
            "$speaker：$text"
        }.joinToString("\n")
        if (transcript.isBlank()) {
            conversationRepository.markConsolidatedUntil(sessionId, pending.last().createdAt)
            return ConsolidationOutcome(createdMemories = 0, summarizedMessages = pending.size, summary = null)
        }

        // 计时器请求（「一分钟后提醒我喝水」）由工具处理，不是目标/画像。
        // 把这些整轮从「承诺/偏好挖掘」的输入里剔掉，避免把「喝水」「洗衣服」记成待办。
        val timerTurnIds = pending.asSequence()
            .filter { it.role == MessageRole.USER }
            .filter { ReminderSlotParser.parseRequest(MessageProjection.text(it)) != null }
            .map { it.turnId }
            .toSet()
        val miningTranscript = if (timerTurnIds.isEmpty()) {
            transcript
        } else {
            pending
                .filterNot { it.turnId in timerTurnIds }
                .mapNotNull { message ->
                    val text = MessageProjection.transcript(message)
                    if (text.isBlank()) return@mapNotNull null
                    val speaker = if (message.role == MessageRole.USER) "用户" else personaName
                    "$speaker：$text"
                }
                .joinToString("\n")
        }

        val previousDigest = runCatching { memoryRepository.digestForSession(sessionId) }.getOrNull()
        val extraction = if (languageModel.isConfigured) {
            runCatching {
                languageModel.complete(
                    promptBuilder.buildMemoryExtraction(
                        transcript = transcript,
                        personaName = personaName,
                        sessionId = sessionId,
                        previousDigest = previousDigest?.content,
                        knownFacts = runCatching {
                            memoryRepository.candidates(now, KNOWN_FACT_HINTS)
                                .filter { it.layer != MemoryLayer.SHORT_TERM }
                                .take(12)
                                .map { it.content }
                        }.getOrDefault(emptyList()),
                    ),
                    temperature = 0.2f,
                )
            }.getOrNull()?.let(MemoryExtractionParser::parse)
        } else {
            null
        }

        val digestText = writeDigest(
            sessionId = sessionId,
            previous = previousDigest,
            extraction = extraction,
            messages = pending,
            now = now,
        )
        val digestUpdated = digestText != null && digestText != previousDigest?.content

        // 模型抽不出来时退回正则：宁可记得粗一点，也不要这一段什么都没留下。
        val candidates = extraction?.memories?.takeIf { it.isNotEmpty() }
            ?: pending
                .filter { MessageProjection.isMemoryCandidate(it) }
                .flatMap { extractor.extract(MessageProjection.text(it), personaName) }
        val written = memoryWriter.reconcile(candidates, sessionId)

        // 偏好/惯例挖掘：与一次性记忆分开沉淀，冲突交由画像账本处理。
        val mining = if (miningTranscript.isBlank()) {
            null
        } else {
            runCatching { intentionMiner?.mine(miningTranscript, sessionId) }.getOrNull()
        }
        // 承诺/目标挖掘：进入可跟进账本，由主动性引擎按截止时间提醒。
        val goalMining = if (miningTranscript.isBlank()) {
            null
        } else {
            runCatching { goalMiner?.mine(miningTranscript, sessionId) }.getOrNull()
        }

        maybeDecay(now)

        conversationRepository.markConsolidatedUntil(sessionId, pending.last().createdAt)

        val intentionCount = (mining?.created ?: 0) + (mining?.reinforced ?: 0) + (goalMining?.created ?: 0)
        return ConsolidationOutcome(
            createdMemories = written.created + intentionCount,
            summarizedMessages = pending.size,
            summary = digestText,
            reinforcedMemories = written.reinforced + written.rewritten,
            digestUpdated = digestUpdated,
            nickname = extraction?.nickname,
        )
    }

    /**
     * 滚动重写「最近的你」：一个会话只留一条，新的一段对话叠在旧印象上。
     * 模型这次没给出可用的新印象时，宁可保留旧的，也不要写一段更差的进去。
     * 返回写完之后的那段文字（保留旧的时候返回旧文本）。
     */
    private suspend fun writeDigest(
        sessionId: String,
        previous: MemoryItem?,
        extraction: MemoryExtraction?,
        messages: List<ChatMessage>,
        now: Long,
    ): String? {
        val remoteText = extraction?.digest
        val text: String
        val importance: Float
        val valence: Float
        if (remoteText != null) {
            text = remoteText
            importance = extraction.digestImportance
            valence = extraction.digestValence
        } else if (previous == null) {
            text = localSummary(messages)
            importance = 0.45f
            valence = 0f
        } else {
            return previous.content
        }

        if (previous == null) {
            attempt {
                memoryRepository.insert(
                    MemoryItem(
                        id = Ids.newId("mem"),
                        layer = MemoryLayer.SHORT_TERM,
                        category = MemoryCategory.SUMMARY,
                        content = text,
                        keywords = TextSignals.bigrams(text).take(16),
                        importance = importance,
                        emotionalValence = valence,
                        createdAt = now,
                        lastAccessedAt = now,
                        status = MemoryStatus.ACTIVE,
                        sessionId = sessionId,
                    ),
                )
            }
            return text
        }

        // 印象的分量也会变：一段平常的日子和一段很难的日子，不该是同一个重量。
        val blended = (previous.importance * 0.6f + importance * 0.4f).coerceIn(0.2f, 0.9f)
        attempt {
            memoryRepository.update(
                previous.copy(
                    content = text,
                    keywords = TextSignals.bigrams(text).take(16),
                    importance = blended,
                    emotionalValence = valence,
                    evidenceCount = (previous.evidenceCount + 1).coerceAtMost(99),
                    lastSeenAt = now,
                    status = MemoryStatus.ACTIVE,
                    ttlAt = null,
                ),
            )
        }
        return text
    }

    /**
     * 衰减一天最多跑一次。
     *
     * 整理本身是「按需触发」的，可能十分钟里被叫醒两次；衰减是按天算的，
     * 跑两次就会掉两天的量，一个月下来记忆会比设计上模糊得多。
     */
    private suspend fun maybeDecay(now: Long) {
        val sweeper = decay ?: return
        val last = runCatching { memoryRepository.maintenanceMark(DECAY_MARK) }.getOrNull() ?: 0L
        if (now - last < DECAY_INTERVAL_MS) return
        attempt { sweeper.sweep() }
        attempt { memoryRepository.setMaintenanceMark(DECAY_MARK, now) }
    }

    private fun localSummary(messages: List<ChatMessage>): String {
        val userLines = messages
            .filter { it.role == MessageRole.USER }
            .map { TextSignals.compact(it.content, 42) }
            .map { it.replaceFirst("我", "你") }
            .takeLast(3)
        return "这段时间你提到：${userLines.joinToString("；")}。我都收着了。"
    }

    private companion object {
        const val DECAY_MARK = "memory.decay.at"
        const val DECAY_INTERVAL_MS = 20L * 60 * 60 * 1000
        const val KNOWN_FACT_HINTS = 120
    }
}
