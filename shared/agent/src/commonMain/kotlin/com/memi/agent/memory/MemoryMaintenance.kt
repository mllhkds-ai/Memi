package com.memi.agent.memory

import com.memi.agent.persona.PersonaGrowthEngine
import com.memi.agent.recollection.RecollectionWriter
import com.memi.agent.support.attempt
import com.memi.domain.model.DynamicState
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一次完整的「她想起来了」：巩固记忆、留一段回忆、看看自己有没有变。
 *
 * 这是后台入口，聊天页不再直接调整理。慢一点没关系，用户看不见；
 * 但要求同一时刻只跑一份，否则两个后台任务同时写摘要会把彼此覆盖。
 */
class MemoryMaintenance(
    private val conversationRepository: ConversationRepository,
    private val personaRepository: PersonaRepository,
    private val memoryRepository: MemoryRepository,
    private val consolidator: SessionConsolidator,
    private val recollectionWriter: RecollectionWriter? = null,
    private val growthEngine: PersonaGrowthEngine? = null,
    private val time: TimeProvider,
) {

    data class Report(
        val sessionId: String,
        val summarizedMessages: Int,
        val newMemories: Int,
        val reinforcedMemories: Int,
        val digestUpdated: Boolean,
        val recollected: Boolean,
        val growthReason: String?,
    )

    private val mutex = Mutex()
    private var lastRunAt = 0L

    /**
     * @param sessionId 指定会话；null 表示最近那个。
     * @param force 用户主动点了「让她再想想」时走这条，跳过轮数门槛。
     */
    suspend fun run(sessionId: String? = null, force: Boolean = false): Report? = mutex.withLock {
        val now = time.nowMillis()
        // 防抖：后台可能被连续唤醒（每次切走都 flush 一次），没必要每次都真的整理。
        if (!force && lastRunAt > 0L && now - lastRunAt < MIN_INTERVAL_MS) return@withLock null

        val session = sessionId
            ?.let { id -> conversationRepository.observeSessionsSafely()?.firstOrNull { it.id == id } }
            ?: conversationRepository.latestSession()
            ?: return@withLock null

        val pendingTurns = runCatching { conversationRepository.pendingTurnCount(session.id) }
            .getOrDefault(0)
        val pendingMessages = runCatching { conversationRepository.pendingMessages(session.id) }
            .getOrDefault(emptyList())
        if (!force && pendingTurns < MIN_TURNS && pendingMessages.size < MIN_MESSAGES) {
            return@withLock null
        }
        if (pendingMessages.isEmpty()) return@withLock null

        val outcome = runCatching { consolidator.consolidate(session.id) }.getOrNull()
        lastRunAt = now

        // 称呼是用户亲口给的，一旦出现就长期生效，只在她自己没提过时补。
        outcome?.nickname?.let { nickname ->
            attempt { growthEngine?.adoptNickname(nickname, now) }
        }

        val recollected = runCatching { recollectionWriter?.generate()?.let { true } ?: false }
            .getOrDefault(false)

        val growthReason = runCatching { evaluateGrowth(now) }.getOrNull()

        return@withLock Report(
            sessionId = session.id,
            summarizedMessages = outcome?.summarizedMessages ?: 0,
            newMemories = outcome?.createdMemories ?: 0,
            reinforcedMemories = outcome?.reinforcedMemories ?: 0,
            digestUpdated = outcome?.digestUpdated ?: false,
            recollected = recollected,
            growthReason = growthReason,
        )
    }

    private suspend fun evaluateGrowth(now: Long): String? {
        val engine = growthEngine ?: return null
        val state = runCatching { personaRepository.state() }.getOrNull() ?: return null
        val memoryCount = runCatching {
            memoryRepository.all().count { it.status == MemoryStatus.ACTIVE }
        }.getOrDefault(0)
        val daysTogether = daysTogether(state, now)
        val outcome = engine.evaluate(
            state = state,
            memoryCount = memoryCount,
            now = now,
            daysTogether = daysTogether,
        ) ?: return null
        return outcome.reason
    }

    private fun daysTogether(state: DynamicState, now: Long): Int {
        val first = when {
            state.firstInteractionAt > 0L -> state.firstInteractionAt
            else -> return 1
        }
        val days = (now - first) / DAY_MILLIS
        return (days + 1).toInt().coerceAtLeast(1)
    }

    private suspend fun ConversationRepository.observeSessionsSafely() =
        runCatching { allSessions() }.getOrNull()

    private companion object {
        const val MIN_TURNS = 3
        const val MIN_MESSAGES = 6
        /** 两次自动整理之间至少隔十分钟；用户主动触发不受这个限制。 */
        const val MIN_INTERVAL_MS = 10L * 60 * 1000
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
