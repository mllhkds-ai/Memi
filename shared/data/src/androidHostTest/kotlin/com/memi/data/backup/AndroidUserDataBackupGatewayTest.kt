package com.memi.data.backup

import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.backup.BackupRestoreOptions
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.AppSettings
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.ChatSession
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalSource
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageRole
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.ProactiveLevel
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.Recollection
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.repository.SkillSettingsRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidUserDataBackupGatewayTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun exportThenRestoreReplacesAllDataAndKeepsApiKey() = runTest {
        val root = newTempDir()
        val filesDir = File(root, "files").apply { mkdirs() }
        File(filesDir, "avatars").mkdirs()
        File(filesDir, "chat_images").mkdirs()
        File(filesDir, "avatars/me.png").writeBytes(byteArrayOf(1, 2))
        File(filesDir, "chat_images/keep.jpg").writeBytes(byteArrayOf(3, 4))

        val conversation = FakeConversationRepository()
        val persona = FakePersonaRepository()
        val memory = FakeMemoryRepository()
        val intentions = FakeIntentionRepository()
        val goals = FakeGoalRepository()
        val recollections = FakeRecollectionRepository()
        val proactive = FakeProactiveRepository()
        val settings = FakeSettingsRepository()
        val skills = FakeSkillSettingsRepository(all = listOf("timer", "calendar", "review"))
        val audits = FakeAgentAuditRepository()

        seedData(
            conversation, persona, memory, intentions, goals, recollections, proactive,
            settings, skills, audits,
        )

        val gateway = gateway(filesDir, conversation, persona, memory, intentions, goals, recollections, proactive, settings, skills, audits)
        val archive = File(root, "backup.zip")
        val manifest = gateway.exportToFile(archive.path).getOrThrow()

        assertEquals("米米", manifest.personaName)
        assertEquals(2, manifest.counts.messages)
        assertEquals(2, manifest.counts.mediaFiles)
        assertEquals(1, manifest.counts.memories)

        // 模拟"换机/清数据"：结构化数据与图片全部换成本机另一份。
        conversation.replaceAll(
            listOf(ChatSession("local", "本机的对话", 1, 2)),
            listOf(ChatMessages.text("local-m", "local", MessageRole.USER, "本机消息", 1)),
        )
        memory.clearAll()
        persona.saveCore(DefaultPersona.create().copy(name = "本机人格"))
        persona.saveState(DynamicState(intimacy = 1))
        intentions.clearAll()
        goals.clearAll()
        recollections.clearAll()
        proactive.clearAll()
        audits.clear()
        settings.updateConfig("https://local.example.com", "local-model", 0.2f, true)
        settings.setAutoPlayTts(false)
        skills.replaceDisabled(emptySet())
        File(filesDir, "avatars").deleteRecursively()
        File(filesDir, "chat_images").deleteRecursively()
        File(filesDir, "chat_images").mkdirs()
        File(filesDir, "chat_images/stale.jpg").writeBytes(byteArrayOf(9))

        val outcome = gateway.restoreBackup(archive.path).getOrThrow()

        assertEquals(2, outcome.restoredMediaFiles)
        assertEquals(1, outcome.indexedMemories)
        assertEquals(listOf("s1"), conversation.sessions.map { it.id })
        assertEquals(listOf("m1", "m2"), conversation.messages.map { it.id })
        assertEquals("米米", persona.core().name)
        assertEquals(42, persona.state().intimacy)
        assertEquals(1, memory.items.size)
        assertEquals("mem1", memory.items.single().id)
        assertEquals(1, intentions.items.size)
        assertEquals(1, goals.items.size)
        assertEquals(1, recollections.items.size)
        assertEquals(1, proactive.items.size)
        assertEquals(1, audits.entries.size)
        assertEquals(setOf("timer"), skills.enabledSkillIds.value)

        // 模型配置一起恢复；API Key 永远不碰。
        assertEquals("https://old.example.com", settings.settings.value.baseUrl)
        assertEquals("old-model", settings.settings.value.model)
        assertEquals(0.5f, settings.settings.value.temperature)
        assertTrue(settings.settings.value.autoPlayTts)
        assertTrue(settings.settings.value.onboardingCompleted)
        assertEquals("keep-me", settings.apiKey)

        // 旧图清掉，备份里的图落回原位。
        assertFalse(File(filesDir, "chat_images/stale.jpg").exists())
        assertEquals(
            listOf<Byte>(1, 2),
            File(filesDir, "avatars/me.png").readBytes().toList(),
        )
        assertEquals(
            listOf<Byte>(3, 4),
            File(filesDir, "chat_images/keep.jpg").readBytes().toList(),
        )
    }

    @Test
    fun restoreWithoutSettingsKeepsLocalConfigButCompletesOnboarding() = runTest {
        val root = newTempDir()
        val filesDir = File(root, "files").apply { mkdirs() }
        val conversation = FakeConversationRepository()
        val persona = FakePersonaRepository()
        val memory = FakeMemoryRepository()
        val intentions = FakeIntentionRepository()
        val goals = FakeGoalRepository()
        val recollections = FakeRecollectionRepository()
        val proactive = FakeProactiveRepository()
        val settings = FakeSettingsRepository()
        val skills = FakeSkillSettingsRepository(emptyList())
        val audits = FakeAgentAuditRepository()
        seedData(
            conversation, persona, memory, intentions, goals, recollections, proactive,
            settings, skills, audits,
        )

        val gateway = gateway(filesDir, conversation, persona, memory, intentions, goals, recollections, proactive, settings, skills, audits)
        val archive = File(root, "backup.zip")
        val exported = gateway.exportToFile(archive.path)
        assertTrue(exported.isSuccess, exported.exceptionOrNull()?.message)

        settings.updateConfig("https://local.example.com", "local-model", 0.2f, false)
        settings.setAutoPlayTts(false)
        settings.setOnboardingCompleted(false)

        val restored = gateway.restoreBackup(
            sourcePath = archive.path,
            options = BackupRestoreOptions(restoreSettings = false),
        )
        assertTrue(restored.isSuccess, restored.exceptionOrNull()?.message)

        assertEquals("https://local.example.com", settings.settings.value.baseUrl)
        assertEquals("local-model", settings.settings.value.model)
        assertEquals(0.2f, settings.settings.value.temperature)
        assertFalse(settings.settings.value.autoPlayTts)
        // 恢复后不该再被引导页拦一次。
        assertTrue(settings.settings.value.onboardingCompleted)
    }

    @Test
    fun inspectBackupReturnsManifestWithoutTouchingLocalData() = runTest {
        val root = newTempDir()
        val filesDir = File(root, "files").apply { mkdirs() }
        val conversation = FakeConversationRepository()
        val persona = FakePersonaRepository()
        val memory = FakeMemoryRepository()
        val intentions = FakeIntentionRepository()
        val goals = FakeGoalRepository()
        val recollections = FakeRecollectionRepository()
        val proactive = FakeProactiveRepository()
        val settings = FakeSettingsRepository()
        val skills = FakeSkillSettingsRepository(emptyList())
        val audits = FakeAgentAuditRepository()
        seedData(
            conversation, persona, memory, intentions, goals, recollections, proactive,
            settings, skills, audits,
        )

        val gateway = gateway(filesDir, conversation, persona, memory, intentions, goals, recollections, proactive, settings, skills, audits)
        val archive = File(root, "backup.zip")
        val exported = gateway.exportToFile(archive.path)
        assertTrue(exported.isSuccess, exported.exceptionOrNull()?.message)

        val preview = gateway.inspectBackup(archive.path).getOrThrow()
        assertEquals("米米", preview.manifest.personaName)
        assertEquals(1, preview.manifest.counts.sessions)
        assertEquals(archive.absolutePath, preview.sourcePath)
        // 只是预览，本机人格没变。
        assertEquals("米米", persona.core().name)
    }

    private suspend fun seedData(
        conversation: FakeConversationRepository,
        persona: FakePersonaRepository,
        memory: FakeMemoryRepository,
        intentions: FakeIntentionRepository,
        goals: FakeGoalRepository,
        recollections: FakeRecollectionRepository,
        proactive: FakeProactiveRepository,
        settings: FakeSettingsRepository,
        skills: FakeSkillSettingsRepository,
        audits: FakeAgentAuditRepository,
    ) {
        conversation.sessions += ChatSession("s1", "和米米的对话", 10, 20, 15)
        conversation.messages += ChatMessage(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            content = "在呢",
            createdAt = 12,
            blocks = listOf(
                MessageBlock.Image("chat_images/keep.jpg", 100, 100, "image/jpeg"),
                MessageBlock.Text("在呢"),
            ),
        )
        conversation.messages += ChatMessage(
            id = "m2",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            content = "",
            createdAt = 13,
            blocks = listOf(
                MessageBlock.ActionCard(
                    ActionCardPayload(
                        kind = ActionCardKind.TIMER,
                        state = ActionCardState.SUCCESS,
                        title = "时间到了",
                        actions = emptyList(),
                        createdAt = 13,
                    ),
                ),
            ),
        )
        conversation.publish()

        persona.saveCore(DefaultPersona.create().copy(avatarImagePath = "avatars/me.png"))
        persona.saveState(DynamicState(intimacy = 42))

        memory.items += MemoryItem(
            id = "mem1",
            layer = MemoryLayer.EPISODIC,
            category = MemoryCategory.EVENT,
            content = "一起看过海",
            keywords = listOf("海"),
            importance = 0.8f,
            createdAt = 1,
            lastAccessedAt = 2,
            status = MemoryStatus.ACTIVE,
        )
        intentions.items += IntentionProfile(
            id = "i1",
            kind = IntentionKind.PREFERENCE,
            subject = "咖啡",
            statement = "喜欢冰美式",
            firstSeenAt = 1,
            lastSeenAt = 2,
        )
        goals.items += Goal(
            id = "g1",
            title = "周末去看展",
            source = GoalSource.SELF,
            status = GoalStatus.OPEN,
            createdAt = 3,
        )
        recollections.items += Recollection(
            id = "r1",
            title = "那个下午",
            summary = "聊了很久",
            highlights = listOf("海"),
            periodStart = 1,
            periodEnd = 2,
            messageCount = 2,
            createdAt = 3,
        )
        proactive.items += ProactiveSuggestion(
            id = "p1",
            kind = ProactiveKind.PROMISE_DUE,
            level = ProactiveLevel.REMIND,
            status = ProactiveStatus.PENDING,
            title = "答应的事",
            body = "别忘了",
            createdAt = 1,
            triggerAt = 2,
            dedupeKey = "p1",
        )
        audits.record(
            AgentAuditEntry(
                id = "a1",
                type = AgentAuditType.SKILL_ACTIVATED,
                skillId = "timer",
                skillName = "倒计时",
                success = true,
                createdAt = 5,
            ),
        )
        settings.updateConfig("https://old.example.com", "old-model", 0.5f, true)
        settings.setAutoPlayTts(true)
        settings.saveApiKey("keep-me")
        settings.setOnboardingCompleted(true)
        skills.replaceDisabled(setOf("calendar", "review"))
    }

    @Suppress("LongParameterList")
    private fun gateway(
        filesDir: File,
        conversation: ConversationRepository,
        persona: PersonaRepository,
        memory: MemoryRepository,
        intentions: IntentionRepository,
        goals: GoalRepository,
        recollections: RecollectionRepository,
        proactive: ProactiveRepository,
        settings: SettingsRepository,
        skills: SkillSettingsRepository,
        audits: AgentAuditRepository,
    ) = AndroidUserDataBackupGateway(
        filesDir = filesDir,
        appVersion = "0.2.1-test",
        allSkillIds = listOf("timer", "calendar", "review"),
        conversationRepository = conversation,
        personaRepository = persona,
        memoryRepository = memory,
        intentionRepository = intentions,
        goalRepository = goals,
        recollectionRepository = recollections,
        proactiveRepository = proactive,
        settingsRepository = settings,
        skillSettingsRepository = skills,
        auditRepository = audits,
    )

    private fun newTempDir(): File =
        Files.createTempDirectory("memi-gateway-test").toFile().also { tempDirs += it }
}

private class FakeConversationRepository : ConversationRepository {
    val sessions = mutableListOf<ChatSession>()
    val messages = mutableListOf<ChatMessage>()
    private val sessionsFlow = MutableStateFlow<List<ChatSession>>(emptyList())
    private val messagesFlow = MutableStateFlow<List<ChatMessage>>(emptyList())

    fun publish() {
        sessionsFlow.value = sessions.toList()
        messagesFlow.value = messages.toList()
    }

    override fun observeSessions(): Flow<List<ChatSession>> = sessionsFlow
    override fun observeMessages(sessionId: String): Flow<List<ChatMessage>> =
        messagesFlow.map { list -> list.filter { it.sessionId == sessionId } }

    override fun observeAllMessages(): Flow<List<ChatMessage>> = messagesFlow

    override suspend fun latestSession(): ChatSession? = sessions.maxByOrNull { it.updatedAt }

    override suspend fun createSession(title: String, createdAt: Long): ChatSession {
        val session = ChatSession("s-${sessions.size + 1}", title, createdAt, createdAt)
        sessions += session
        publish()
        return session
    }

    override suspend fun appendMessage(message: ChatMessage) {
        messages += message
        publish()
    }

    override suspend fun renameSession(id: String, title: String) {
        val index = sessions.indexOfFirst { it.id == id }
        if (index >= 0) sessions[index] = sessions[index].copy(title = title)
        publish()
    }

    override suspend fun messagesFor(sessionId: String, limit: Int): List<ChatMessage> =
        messages.filter { it.sessionId == sessionId }.takeLast(limit)

    override suspend fun messagesSince(sinceMillis: Long): List<ChatMessage> =
        messages.filter { it.createdAt >= sinceMillis }.sortedBy { it.createdAt }

    override suspend fun pendingMessages(sessionId: String): List<ChatMessage> =
        messages.filter { it.sessionId == sessionId }

    override suspend fun markConsolidatedUntil(sessionId: String, timestamp: Long) {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) sessions[index] = sessions[index].copy(consolidatedUntil = timestamp)
        publish()
    }

    override suspend fun firstSessionAt(): Long? = sessions.minOfOrNull { it.createdAt }

    override suspend fun clearMessages() {
        messages.clear()
        publish()
    }

    override suspend fun clearAll() {
        sessions.clear()
        messages.clear()
        publish()
    }

    override suspend fun allSessions(): List<ChatSession> = sessions.toList()

    override suspend fun replaceAll(sessions: List<ChatSession>, messages: List<ChatMessage>) {
        this.sessions.clear()
        this.sessions += sessions
        this.messages.clear()
        this.messages += messages
        publish()
    }
}

private class FakePersonaRepository : PersonaRepository {
    private val coreFlow = MutableStateFlow(DefaultPersona.create())
    private val stateFlow = MutableStateFlow(DynamicState())

    override fun observeCore(): Flow<PersonaCore> = coreFlow
    override fun observeState(): Flow<DynamicState> = stateFlow
    override suspend fun core(): PersonaCore = coreFlow.value
    override suspend fun state(): DynamicState = stateFlow.value

    override suspend fun saveState(state: DynamicState) {
        stateFlow.value = state
    }

    override suspend fun saveCore(core: PersonaCore) {
        coreFlow.value = core
    }
}

private class FakeMemoryRepository : MemoryRepository {
    val items = mutableListOf<MemoryItem>()
    private val flow = MutableStateFlow<List<MemoryItem>>(emptyList())

    override fun observeAll(): Flow<List<MemoryItem>> = flow
    override suspend fun candidates(now: Long, limit: Int): List<MemoryItem> = items.take(limit)
    override suspend fun all(): List<MemoryItem> = items.toList()
    override suspend fun byIds(ids: Set<String>): List<MemoryItem> = items.filter { it.id in ids }

    override suspend fun insert(item: MemoryItem) {
        items.removeAll { it.id == item.id }
        items += item
        flow.value = items.toList()
    }

    override suspend fun touch(ids: List<String>, now: Long) = Unit
    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
        flow.value = items.toList()
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

private class FakeIntentionRepository : IntentionRepository {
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
        if (index >= 0) items[index] = items[index].copy(status = status)
        flow.value = items.toList()
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

private class FakeGoalRepository : GoalRepository {
    val items = mutableListOf<Goal>()
    private val flow = MutableStateFlow<List<Goal>>(emptyList())

    override fun observeOpen(): Flow<List<Goal>> =
        flow.map { list -> list.filter { it.status == GoalStatus.OPEN } }

    override suspend fun all(): List<Goal> = items.toList()
    override suspend fun open(): List<Goal> = items.filter { it.status == GoalStatus.OPEN }
    override suspend fun byId(id: String): Goal? = items.firstOrNull { it.id == id }

    override suspend fun insert(goal: Goal) {
        items.removeAll { it.id == goal.id }
        items += goal
        flow.value = items.toList()
    }

    override suspend fun findOpenByTitle(title: String): Goal? =
        open().firstOrNull { it.title == title }

    override suspend fun setStatus(id: String, status: GoalStatus, completedAt: Long?) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(status = status, completedAt = completedAt)
        flow.value = items.toList()
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

private class FakeRecollectionRepository : RecollectionRepository {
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

private class FakeProactiveRepository : ProactiveRepository {
    val items = mutableListOf<ProactiveSuggestion>()
    private val flow = MutableStateFlow<List<ProactiveSuggestion>>(emptyList())

    override fun observePending(): Flow<List<ProactiveSuggestion>> =
        flow.map { list -> list.filter { it.status == ProactiveStatus.PENDING } }

    override fun observeVisible(): Flow<List<ProactiveSuggestion>> =
        flow.map { list ->
            list.filter {
                it.status == ProactiveStatus.PENDING || it.status == ProactiveStatus.SHOWN
            }
        }

    override suspend fun pending(): List<ProactiveSuggestion> =
        items.filter { it.status == ProactiveStatus.PENDING }

    override suspend fun visible(): List<ProactiveSuggestion> =
        items.filter {
            it.status == ProactiveStatus.PENDING || it.status == ProactiveStatus.SHOWN
        }

    override suspend fun insert(suggestion: ProactiveSuggestion) {
        items.removeAll { it.id == suggestion.id }
        items += suggestion
        flow.value = items.toList()
    }

    override suspend fun existsByDedupeKey(key: String): Boolean =
        items.any { it.dedupeKey == key }

    override suspend fun setStatus(id: String, status: ProactiveStatus) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(status = status)
        flow.value = items.toList()
    }

    override suspend fun clearAll() {
        items.clear()
        flow.value = emptyList()
    }
}

private class FakeSettingsRepository : SettingsRepository {
    private val state = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = state.asStateFlow()
    var apiKey: String? = null
        private set

    override suspend fun updateConfig(
        baseUrl: String,
        model: String,
        temperature: Float,
        enableThinking: Boolean,
    ) {
        state.value = state.value.copy(
            baseUrl = baseUrl,
            model = model,
            temperature = temperature,
            enableThinking = enableThinking,
        )
    }

    override suspend fun saveApiKey(apiKey: String) {
        this.apiKey = apiKey
        state.value = state.value.copy(hasApiKey = true)
    }

    override suspend fun clearApiKey() {
        apiKey = null
        state.value = state.value.copy(hasApiKey = false)
    }

    override suspend fun apiKey(): String? = apiKey
    override suspend fun apiKeyForHost(host: String?): String? = apiKey

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        state.value = state.value.copy(onboardingCompleted = completed)
    }

    override suspend fun setAutoPlayTts(enabled: Boolean) {
        state.value = state.value.copy(autoPlayTts = enabled)
    }
}

private class FakeSkillSettingsRepository(all: List<String>) : SkillSettingsRepository {
    private val allSkillIds = all.toSet()
    private val enabled = MutableStateFlow(allSkillIds)
    override val enabledSkillIds: StateFlow<Set<String>> = enabled.asStateFlow()

    override suspend fun setSkillEnabled(skillId: String, enabled: Boolean) {
        this.enabled.value = if (enabled) {
            this.enabled.value + skillId
        } else {
            this.enabled.value - skillId
        }
    }

    override suspend fun replaceDisabled(disabledSkillIds: Set<String>) {
        enabled.value = allSkillIds - disabledSkillIds
    }
}

private class FakeAgentAuditRepository : AgentAuditRepository {
    val entries = mutableListOf<AgentAuditEntry>()
    private val flow = MutableStateFlow<List<AgentAuditEntry>>(emptyList())

    override fun observeRecent(limit: Int): Flow<List<AgentAuditEntry>> =
        flow.map { list -> list.sortedByDescending { it.createdAt }.take(limit) }

    override suspend fun record(entry: AgentAuditEntry) {
        entries += entry
        flow.value = entries.toList()
    }

    override suspend fun clear() {
        entries.clear()
        flow.value = emptyList()
    }

    override suspend fun replaceAll(entries: List<AgentAuditEntry>) {
        this.entries.clear()
        this.entries += entries
        flow.value = this.entries.toList()
    }
}
