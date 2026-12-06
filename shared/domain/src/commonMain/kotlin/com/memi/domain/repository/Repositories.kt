package com.memi.domain.repository

import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.model.AppSettings
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.DynamicState
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.PersonaGrowthRecord
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.Recollection
import com.memi.domain.model.ProactiveSuggestion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

interface ConversationRepository {
    fun observeSessions(): Flow<List<ChatSession>>

    fun observeMessages(sessionId: String): Flow<List<ChatMessage>>

    /** 全部消息的时间线：单流对话把历史会话也接在同一条线上。 */
    fun observeAllMessages(): Flow<List<ChatMessage>>

    suspend fun latestSession(): ChatSession?

    suspend fun createSession(title: String, createdAt: Long): ChatSession

    suspend fun appendMessage(message: ChatMessage)

    /**
     * 只用于卡片状态回写：同 id 覆盖，不改变会话排序。
     * 普通消息仍然走 [appendMessage]。
     */
    suspend fun updateMessage(message: ChatMessage) = appendMessage(message)

    /** 按 id 取单条消息，用于卡片状态回写前的定位。 */
    suspend fun messageById(id: String): ChatMessage? = null

    suspend fun renameSession(id: String, title: String)

    suspend fun messagesFor(sessionId: String, limit: Int): List<ChatMessage>

    suspend fun messagesSince(sinceMillis: Long): List<ChatMessage>

    /** 上次整理之后新增的消息，用于会话结束时的轻量巩固。 */
    suspend fun pendingMessages(sessionId: String): List<ChatMessage>

    /**
     * 上次整理之后新增的轮数。连发的一组气泡共享 turnId，只算一轮。
     * 默认 0：不实现也不会改变既有行为，实现方按需覆盖。
     */
    suspend fun pendingTurnCount(sessionId: String): Int = 0

    suspend fun markConsolidatedUntil(sessionId: String, timestamp: Long)

    suspend fun firstSessionAt(): Long?

    /** 只清空消息，保留会话与记忆。 */
    suspend fun clearMessages()

    suspend fun clearAll()

    /** 导出时一次性读出全部会话（含旧会话）。 */
    suspend fun allSessions(): List<ChatSession> = observeSessions().first()

    /**
     * 整体替换会话与消息，用于备份恢复。
     *
     * 必须保留会话 id：消息里的 `sessionId` 与图片路径都按原样恢复，
     * 缺失会话会让恢复后的历史变成孤儿消息。默认实现只能逐条追加，
     * 具体仓库应覆盖成一次事务写入。
     */
    suspend fun replaceAll(sessions: List<ChatSession>, messages: List<ChatMessage>) {
        clearAll()
        messages.sortedBy { it.createdAt }.forEach { appendMessage(it) }
    }
}

interface MemoryRepository {
    fun observeAll(): Flow<List<MemoryItem>>

    suspend fun candidates(now: Long, limit: Int): List<MemoryItem>

    suspend fun all(): List<MemoryItem>

    suspend fun byIds(ids: Set<String>): List<MemoryItem>

    suspend fun insert(item: MemoryItem)

    suspend fun touch(ids: List<String>, now: Long)

    suspend fun delete(id: String)

    suspend fun clearAll()

    /**
     * 覆盖一条已有记忆（强化、衰减、合并都走这里）。
     *
     * 不能拿 [insert] 顶替：插入用的是 REPLACE，会把 `access_count`、
     * `last_accessed_at` 一起重置，等于把「她被想起过多少次」抹掉。
     */
    suspend fun update(item: MemoryItem) = insert(item)

    /** 衰减只动这两个字段，避免整条读改写把并发写入的正文盖回去。 */
    suspend fun updateLifecycle(id: String, importance: Float, status: MemoryStatus) = Unit

    /** 这个会话滚动重写的那条「最近的你」；没有就返回 null。 */
    suspend fun digestForSession(sessionId: String): MemoryItem? = null

    /** 需要参与衰减与清理的记忆（含已淡出的），整理周期里用。 */
    suspend fun forMaintenance(now: Long): List<MemoryItem> =
        all().filter { it.status == MemoryStatus.ACTIVE }

    suspend fun deleteMany(ids: List<String>) = ids.forEach { delete(it) }

    /** 整理周期的小账本（例如「上次衰减时间」），实现方可以不做。 */
    suspend fun maintenanceMark(key: String): Long? = null

    suspend fun setMaintenanceMark(key: String, value: Long) = Unit
}

interface PersonaRepository {
    fun observeCore(): Flow<PersonaCore>

    fun observeState(): Flow<DynamicState>

    suspend fun core(): PersonaCore

    suspend fun state(): DynamicState

    suspend fun saveState(state: DynamicState)

    /** 首次引导写入用户自定义的第一版人格；之后的人格变化仍走慢变量治理。 */
    suspend fun saveCore(core: PersonaCore)

    /** 出厂人格之外的慢变量层。没有实现时退化为「刚认识时的她」。 */
    fun observeGrowth(): Flow<PersonaGrowth> = kotlinx.coroutines.flow.flowOf(PersonaGrowth.default())

    suspend fun growth(): PersonaGrowth = PersonaGrowth.default()

    /** 保存慢变量。[reason] 是这次长大的原因，会写进历史档，页面用一句人话讲给你听。 */
    suspend fun saveGrowth(
        growth: PersonaGrowth,
        reason: String = "",
        recordHistory: Boolean = true,
    ) = Unit

    suspend fun growthHistory(limit: Int): List<PersonaGrowthRecord> = emptyList()

    fun observeGrowthHistory(limit: Int): Flow<List<PersonaGrowthRecord>> =
        kotlinx.coroutines.flow.flowOf(emptyList())

    suspend fun clearGrowth() = Unit
}

interface SettingsRepository {
    val settings: StateFlow<AppSettings>

    suspend fun updateConfig(
        baseUrl: String,
        model: String,
        temperature: Float,
        enableThinking: Boolean = false,
    )

    suspend fun saveApiKey(apiKey: String)

    suspend fun clearApiKey()

    suspend fun apiKey(): String?

    /**
     * 只在 Key 绑定的主机与 [host] 一致时返回密钥。
     * 换供应商地址后返回 null，迫使重新填写，避免密钥被改配置带到别的服务器。
     */
    suspend fun apiKeyForHost(host: String?): String?

    /** 记录首次引导已结束；只影响入口，不删除任何数据。 */
    suspend fun setOnboardingCompleted(completed: Boolean)

    /** 新回复是否自动朗读；默认关闭。 */
    suspend fun setAutoPlayTts(enabled: Boolean)
}


interface SkillSettingsRepository {
    val enabledSkillIds: StateFlow<Set<String>>

    suspend fun setSkillEnabled(skillId: String, enabled: Boolean)

    suspend fun replaceDisabled(disabledSkillIds: Set<String>) {
        val all = enabledSkillIds.value + disabledSkillIds
        all.forEach { id -> setSkillEnabled(id, id !in disabledSkillIds) }
    }
}

interface AgentAuditRepository {
    fun observeRecent(limit: Int): Flow<List<AgentAuditEntry>>

    suspend fun record(entry: AgentAuditEntry)

    suspend fun clear()

    suspend fun replaceAll(entries: List<AgentAuditEntry>) {
        clear()
        entries.sortedBy { it.createdAt }.forEach { record(it) }
    }
}

/** 意图画像（偏好/惯例）的持久化。与一次性记忆分离，独立演进。 */
interface IntentionRepository {
    fun observeAll(): Flow<List<IntentionProfile>>

    suspend fun all(): List<IntentionProfile>

    suspend fun bySubject(subject: String): IntentionProfile?

    suspend fun upsert(profile: IntentionProfile)

    suspend fun updateStatus(id: String, status: com.memi.domain.model.IntentionStatus)

    suspend fun clearAll()
}

/** 目标/承诺的持久化。 */
interface GoalRepository {
    fun observeOpen(): Flow<List<Goal>>

    suspend fun all(): List<Goal>

    suspend fun open(): List<Goal>

    suspend fun byId(id: String): Goal?

    suspend fun insert(goal: Goal)

    /** 按标题相似度找未完成目标，用于抽取去重。 */
    suspend fun findOpenByTitle(title: String): Goal?

    suspend fun setStatus(id: String, status: GoalStatus, completedAt: Long? = null)

    suspend fun clearAll()
}

/** 回忆：把一段共同经历整理成叙述，只读展示，同时沉淀为自传记忆。 */
interface RecollectionRepository {
    fun observeAll(): Flow<List<Recollection>>

    suspend fun all(): List<Recollection>

    suspend fun insert(recollection: Recollection)

    /** 已整理到的时间点，用于只取"还没被回忆过"的对话。 */
    suspend fun latestPeriodEnd(): Long?

    suspend fun clearAll()
}

/** 主动建议队列：引擎写入，UI 读取并标记已展示/忽略。 */
interface ProactiveRepository {
    fun observePending(): Flow<List<ProactiveSuggestion>>

    /** 未处理的建议（PENDING + 已通知的 SHOWN），供 UI 展示卡片。 */
    fun observeVisible(): Flow<List<ProactiveSuggestion>>

    suspend fun pending(): List<ProactiveSuggestion>

    suspend fun visible(): List<ProactiveSuggestion>

    /** 全部建议（含已忽略/已处理），备份时保留完整队列。 */
    suspend fun all(): List<ProactiveSuggestion> = visible()

    suspend fun insert(suggestion: ProactiveSuggestion)

    /** 任意状态下是否已存在该去重键，防止周期扫描重复插入。 */
    suspend fun existsByDedupeKey(key: String): Boolean

    suspend fun setStatus(id: String, status: ProactiveStatus)

    suspend fun clearAll()
}

/**
 * 已排上的倒计时。
 *
 * AlarmManager 里的闹钟能扛住进程被杀，但扛不住关机重启——
 * 重启后系统什么都不记得，只能靠这张表把提醒重新排回去。
 */
interface TimerRepository {
    suspend fun save(timer: PendingTimer)

    suspend fun remove(notificationId: Int)

    suspend fun all(): List<PendingTimer>

    suspend fun byNotificationId(notificationId: Int): PendingTimer? = null

    /** 到点却没被消费掉的提醒：进程被杀或设备关过机。 */
    suspend fun due(nowMillis: Long): List<PendingTimer> = emptyList()
}
