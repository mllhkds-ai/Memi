package com.memi.agent

import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.Ids
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.Recollection
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmException
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.VectorIndexState
import com.memi.domain.repository.VectorIndexStatus
import com.memi.domain.repository.VectorMatch
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.SkillSettingsRepository
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.CalendarRange
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * 落在"不抖"区间的随机值：既不变短也不变长，也不触发"再补一句"。
 * 单测要可重复；抖动本身另有专门用例（`ReplyLengthPlanTest` / `BurstAndRhythmTest`）。
 */
const val NEUTRAL_VARIANCE = 0.5f

class FakeTime(var current: Long = 1_700_000_000_000L) : TimeProvider {
    override fun nowMillis(): Long = current

    fun advance(millis: Long) {
        current += millis
    }
}

class FakeConversationRepository : ConversationRepository {
    val sessions = mutableListOf<ChatSession>()
    val messages = mutableListOf<ChatMessage>()
    private val sessionFlow = MutableStateFlow<List<ChatSession>>(emptyList())
    private val messageFlows = mutableMapOf<String, MutableStateFlow<List<ChatMessage>>>()
    private val allMessageFlow = MutableStateFlow<List<ChatMessage>>(emptyList())

    override fun observeSessions(): Flow<List<ChatSession>> = sessionFlow

    override fun observeMessages(sessionId: String): Flow<List<ChatMessage>> = flowOfMessages(sessionId)

    override fun observeAllMessages(): Flow<List<ChatMessage>> = allMessageFlow

    private fun flowOfMessages(sessionId: String): MutableStateFlow<List<ChatMessage>> =
        messageFlows.getOrPut(sessionId) { MutableStateFlow(messages.filter { it.sessionId == sessionId }) }

    override suspend fun latestSession(): ChatSession? = sessions.maxByOrNull { it.updatedAt }

    override suspend fun createSession(title: String, createdAt: Long): ChatSession {
        val session = ChatSession(Ids.newId("s"), title, createdAt, createdAt)
        sessions += session
        sessionFlow.value = sessions.toList()
        return session
    }

    override suspend fun appendMessage(message: ChatMessage) {
        // 和 SqlConversationRepository 一致：insertMessage 是 INSERT OR REPLACE，
        // 同一 id 再写一次是覆盖（卡片状态回写全靠这个）。
        messages.removeAll { it.id == message.id }
        messages += message
        val index = sessions.indexOfFirst { it.id == message.sessionId }
        if (index >= 0) {
            sessions[index] = sessions[index].copy(updatedAt = message.createdAt)
            sessionFlow.value = sessions.toList()
        }
        flowOfMessages(message.sessionId).value = messages.filter { it.sessionId == message.sessionId }
        allMessageFlow.value = messages.toList()
    }

    override suspend fun renameSession(id: String, title: String) {
        val index = sessions.indexOfFirst { it.id == id }
        if (index >= 0) sessions[index] = sessions[index].copy(title = title)
    }

    override suspend fun messagesFor(sessionId: String, limit: Int): List<ChatMessage> =
        messages.filter { it.sessionId == sessionId }.takeLast(limit)

    override suspend fun messageById(id: String): ChatMessage? =
        messages.firstOrNull { it.id == id }

    override suspend fun messagesSince(sinceMillis: Long): List<ChatMessage> =
        messages.filter { it.createdAt >= sinceMillis }.sortedBy { it.createdAt }

    override suspend fun pendingMessages(sessionId: String): List<ChatMessage> {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return emptyList()
        return messages.filter { it.sessionId == sessionId && it.createdAt > session.consolidatedUntil }
    }

    override suspend fun markConsolidatedUntil(sessionId: String, timestamp: Long) {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) {
            sessions[index] = sessions[index].copy(consolidatedUntil = timestamp)
        }
    }

    override suspend fun firstSessionAt(): Long? = sessions.minOfOrNull { it.createdAt }

    override suspend fun clearMessages() {
        messages.clear()
        messageFlows.values.forEach { it.value = emptyList() }
        allMessageFlow.value = emptyList()
    }

    override suspend fun clearAll() {
        messages.clear()
        sessions.clear()
        sessionFlow.value = emptyList()
        allMessageFlow.value = emptyList()
    }
}

class FakeMemoryRepository : MemoryRepository {
    val items = mutableListOf<MemoryItem>()
    private val flow = MutableStateFlow<List<MemoryItem>>(emptyList())
    private val marks = mutableMapOf<String, Long>()

    override fun observeAll(): Flow<List<MemoryItem>> = flow

    override suspend fun candidates(now: Long, limit: Int): List<MemoryItem> = items
        .filter { item ->
            item.status == MemoryStatus.ACTIVE &&
                item.category != com.memi.domain.model.MemoryCategory.SUMMARY &&
                (item.ttlAt?.let { it > now } ?: true)
        }
        .sortedWith(compareByDescending<MemoryItem> { it.importance }.thenByDescending { it.createdAt })
        .take(limit)

    override suspend fun all(): List<MemoryItem> = items.toList()

    override suspend fun forMaintenance(now: Long): List<MemoryItem> = items
        .filter { it.status == MemoryStatus.ACTIVE || it.status == MemoryStatus.FADED }
        .toList()

    override suspend fun byIds(ids: Set<String>): List<MemoryItem> = items.filter { it.id in ids }

    override suspend fun digestForSession(sessionId: String): MemoryItem? = items
        .filter {
            it.sessionId == sessionId &&
                it.category == com.memi.domain.model.MemoryCategory.SUMMARY
        }
        .maxByOrNull { it.createdAt }

    override suspend fun insert(item: MemoryItem) {
        items.removeAll { it.id == item.id }
        items += item
        flow.value = items.toList()
    }

    override suspend fun update(item: MemoryItem) {
        insert(item)
    }

    override suspend fun updateLifecycle(id: String, importance: Float, status: MemoryStatus) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(importance = importance, status = status)
            flow.value = items.toList()
        }
    }

    override suspend fun maintenanceMark(key: String): Long? = marks[key]

    override suspend fun setMaintenanceMark(key: String, value: Long) {
        marks[key] = value
    }

    override suspend fun touch(ids: List<String>, now: Long) {
        ids.forEach { id ->
            val index = items.indexOfFirst { it.id == id }
            if (index >= 0) {
                items[index] = items[index].copy(
                    lastAccessedAt = now,
                    accessCount = items[index].accessCount + 1,
                )
            }
        }
        flow.value = items.toList()
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
        flow.value = items.toList()
    }

    override suspend fun deleteMany(ids: List<String>) {
        items.removeAll { it.id in ids }
        flow.value = items.toList()
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

class FakePersonaRepository : PersonaRepository {
    var core: PersonaCore = DefaultPersona.create()
    var state: DynamicState = DynamicState()
    var growth: com.memi.domain.model.PersonaGrowth = com.memi.domain.model.PersonaGrowth.default()
    val growthReasonLog = mutableListOf<String>()
    private val coreFlow = MutableStateFlow(core)
    private val stateFlow = MutableStateFlow(state)
    private val growthFlow = MutableStateFlow(growth)

    override fun observeCore(): Flow<PersonaCore> = coreFlow

    override fun observeState(): Flow<DynamicState> = stateFlow

    override fun observeGrowth(): Flow<com.memi.domain.model.PersonaGrowth> = growthFlow

    override suspend fun core(): PersonaCore = core

    override suspend fun state(): DynamicState = state

    override suspend fun growth(): com.memi.domain.model.PersonaGrowth = growth

    override suspend fun saveState(state: DynamicState) {
        this.state = state
        stateFlow.value = state
    }

    override suspend fun saveCore(core: PersonaCore) {
        this.core = core
        coreFlow.value = core
    }

    override suspend fun saveGrowth(
        growth: com.memi.domain.model.PersonaGrowth,
        reason: String,
        recordHistory: Boolean,
    ) {
        this.growth = growth
        growthFlow.value = growth
        growthReasonLog += reason
    }

    override suspend fun clearGrowth() {
        growth = com.memi.domain.model.PersonaGrowth.default()
        growthFlow.value = growth
    }
}

class FakeLanguageModel(
    var configured: Boolean = false,
    var reply: String = "嗯，我在。",
    var summary: String = "用户今天有点累，愿意说出来，也聊到了最近在忙的事。",
    var failStream: Boolean = false,
    /** 非流式调用的固定返回；为空时回落到 [summary]。 */
    var completionOverride: String? = null,
    /** 模拟慢请求，用于验证超时回落。 */
    var completeDelayMillis: Long = 0L,
    /** 每段之间的停顿，用于验证"被打断的一轮不落库"。 */
    var streamDelayMillis: Long = 0L,
    /** 吐出第一段后挂起不再继续，模拟用户中途打断。 */
    var hangAfterFirstChunk: Boolean = false,
) : LanguageModel {
    val prompts = mutableListOf<LlmPrompt>()
    var completeCalls: Int = 0
        private set

    override val isConfigured: Boolean
        get() = configured

    override fun stream(prompt: LlmPrompt, temperature: Float): Flow<String> = flow {
        prompts += prompt
        if (failStream) throw LlmException("模拟网络失败")
        reply.chunked(3).forEachIndexed { index, chunk ->
            if (streamDelayMillis > 0) delay(streamDelayMillis)
            emit(chunk)
            if (hangAfterFirstChunk && index == 0) awaitCancellation()
        }
    }

    override suspend fun complete(prompt: LlmPrompt, temperature: Float): String {
        prompts += prompt
        completeCalls++
        if (completeDelayMillis > 0) kotlinx.coroutines.delay(completeDelayMillis)
        return completionOverride ?: summary
    }

    override suspend fun checkConnection(): Result<Unit> = Result.success(Unit)
}

class FakeVectorIndex(
    dimension: Int = 384,
) : MemoryVectorIndex {
    private val _status = MutableStateFlow(
        VectorIndexStatus(VectorIndexState.READY, "fake-vec", dimension),
    )
    override val status: kotlinx.coroutines.flow.StateFlow<VectorIndexStatus> = _status

    val stored = mutableMapOf<String, FloatArray>()
    var matches: List<VectorMatch> = emptyList()

    override suspend fun initialize(): Boolean = true

    override suspend fun upsert(memoryId: String, vector: FloatArray): Boolean {
        stored[memoryId] = vector
        return true
    }

    override suspend fun remove(memoryId: String) {
        stored.remove(memoryId)
    }

    override suspend fun search(query: FloatArray, limit: Int): List<VectorMatch> = matches.take(limit)

    override suspend fun count(): Int = stored.size

    override suspend fun clear() {
        stored.clear()
    }
}

class FakeToolExecutor : AssistantToolExecutor {
    var result: ToolExecution = ToolExecution(true, "10 分钟后提醒你喝水", ToolKind.TIMER)
    var lastMinutes: Int? = null
    var lastLabel: String? = null
    var lastTriggerAt: Long? = null
    var timerCalls: Int = 0
    val cancelled = mutableListOf<Int>()
    private var nextNotificationId = 9000

    var calendarResult: ToolExecution = ToolExecution(
        success = true,
        message = "今天有 1 个日程：15:00 牙医",
        kind = ToolKind.CALENDAR_QUERY,
    )
    var lastCalendarRange: CalendarRange? = null

    override suspend fun setTimer(minutes: Int, label: String?): ToolExecution {
        lastMinutes = minutes
        lastLabel = label
        return result
    }

    override suspend fun setTimerAt(triggerAt: Long, label: String?): ToolExecution {
        lastTriggerAt = triggerAt
        lastLabel = label
        timerCalls++
        if (!result.success) return result
        return result.copy(
            data = result.data ?: ToolData.Timer(
                triggerAt = triggerAt,
                notificationId = nextNotificationId++,
                minutes = 0,
                label = label,
            ),
        )
    }

    override suspend fun cancelTimer(notificationId: Int): Boolean {
        cancelled += notificationId
        return true
    }

    override suspend fun queryCalendar(range: CalendarRange): ToolExecution {
        lastCalendarRange = range
        return calendarResult
    }

    var createResult: ToolExecution = ToolExecution(true, "已写入日历", ToolKind.CALENDAR_WRITE)
    var lastCreatedDraft: CalendarEventDraft? = null
    var createCalls: Int = 0

    override suspend fun createCalendarEvent(draft: CalendarEventDraft): ToolExecution {
        lastCreatedDraft = draft
        createCalls++
        return createResult
    }

    var upcoming: List<CalendarUpcoming> = emptyList()

    override suspend fun upcomingEvents(
        fromMillis: Long,
        toMillis: Long,
        limit: Int,
    ): List<CalendarUpcoming> = upcoming.take(limit)
}

class FakeAgentAuditRepository : AgentAuditRepository {
    private val _entries = MutableStateFlow<List<AgentAuditEntry>>(emptyList())
    val recorded: List<AgentAuditEntry> get() = _entries.value

    override fun observeRecent(limit: Int): kotlinx.coroutines.flow.Flow<List<AgentAuditEntry>> =
        _entries.map { it.take(limit) }

    override suspend fun record(entry: AgentAuditEntry) {
        _entries.value = (listOf(entry) + _entries.value)
            .sortedByDescending { it.createdAt }
            .take(100)
    }

    override suspend fun clear() {
        _entries.value = emptyList()
    }
}

class FakeGoalRepository : GoalRepository {
    val items = mutableListOf<Goal>()
    private val flow = MutableStateFlow<List<Goal>>(emptyList())

    override fun observeOpen(): Flow<List<Goal>> = flow

    override suspend fun all(): List<Goal> = items.toList()

    override suspend fun open(): List<Goal> =
        items.filter { it.status == GoalStatus.OPEN }

    override suspend fun byId(id: String): Goal? = items.firstOrNull { it.id == id }

    override suspend fun insert(goal: Goal) {
        items.removeAll { it.id == goal.id }
        items += goal
        flow.value = open()
    }

    override suspend fun findOpenByTitle(title: String): Goal? {
        val normalized = com.memi.domain.text.TextSignals.normalize(title.trim())
        return open().firstOrNull { goal ->
            val n = com.memi.domain.text.TextSignals.normalize(goal.title)
            com.memi.domain.text.TextSignals.similarity(n, normalized) >= 0.6f ||
                n.contains(normalized) || normalized.contains(n)
        }
    }

    override suspend fun setStatus(id: String, status: GoalStatus, completedAt: Long?) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(status = status, completedAt = completedAt)
            flow.value = open()
        }
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

class FakeIntentionRepository : IntentionRepository {
    val items = mutableListOf<IntentionProfile>()
    private val flow = MutableStateFlow<List<IntentionProfile>>(emptyList())

    override fun observeAll(): Flow<List<IntentionProfile>> = flow

    override suspend fun all(): List<IntentionProfile> = items.toList()

    override suspend fun bySubject(subject: String): IntentionProfile? =
        items.firstOrNull { it.subject == subject }

    override suspend fun upsert(profile: IntentionProfile) {
        items.removeAll { it.id == profile.id }
        items += profile
        flow.value = items.toList()
    }

    override suspend fun updateStatus(id: String, status: IntentionStatus) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(status = status)
            flow.value = items.toList()
        }
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

class FakeProactiveRepository : ProactiveRepository {
    val items = mutableListOf<ProactiveSuggestion>()
    private val flow = MutableStateFlow<List<ProactiveSuggestion>>(emptyList())

    override fun observePending(): Flow<List<ProactiveSuggestion>> = flow

    override fun observeVisible(): Flow<List<ProactiveSuggestion>> = flow

    override suspend fun pending(): List<ProactiveSuggestion> =
        items.filter { it.status == com.memi.domain.model.ProactiveStatus.PENDING }

    override suspend fun visible(): List<ProactiveSuggestion> =
        items.filter {
            it.status == com.memi.domain.model.ProactiveStatus.PENDING ||
                it.status == com.memi.domain.model.ProactiveStatus.SHOWN
        }

    override suspend fun insert(suggestion: ProactiveSuggestion) {
        items.removeAll { it.id == suggestion.id }
        items += suggestion
        flow.value = items.toList()
    }

    override suspend fun existsByDedupeKey(key: String): Boolean =
        items.any { it.dedupeKey == key }

    override suspend fun setStatus(id: String, status: com.memi.domain.model.ProactiveStatus) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(status = status)
            flow.value = items.toList()
        }
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

class FakeRecollectionRepository : RecollectionRepository {
    val items = mutableListOf<Recollection>()
    private val flow = MutableStateFlow<List<Recollection>>(emptyList())

    override fun observeAll(): Flow<List<Recollection>> = flow

    override suspend fun all(): List<Recollection> = items.toList()

    override suspend fun insert(recollection: Recollection) {
        items.removeAll { it.id == recollection.id }
        items += recollection
        flow.value = items.toList()
    }

    override suspend fun latestPeriodEnd(): Long? = items.maxOfOrNull { it.periodEnd }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

class FakeSkillSettingsRepository(enabled: Set<String>) : SkillSettingsRepository {
    private val _enabled = MutableStateFlow(enabled)
    override val enabledSkillIds: kotlinx.coroutines.flow.StateFlow<Set<String>> = _enabled

    override suspend fun setSkillEnabled(skillId: String, enabled: Boolean) {
        _enabled.value = if (enabled) _enabled.value + skillId else _enabled.value - skillId
    }
}

fun LlmPrompt.allContent(): String = buildString {
    append(system)
    messages.forEach { message ->
        append('\n')
        append(message.content)
    }
}
