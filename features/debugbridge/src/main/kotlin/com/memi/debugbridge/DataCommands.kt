package com.memi.debugbridge

import androidx.core.app.NotificationManagerCompat
import com.memi.domain.agent.AgentFacade
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.model.AppSettings
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.Goal
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.ModelCatalog
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.Recollection
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.repository.TimerRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val DATA_COLLECTIONS = setOf(
    "sessions",
    "messages",
    "memories",
    "persona",
    "growth",
    "intentions",
    "goals",
    "recollections",
    "proactive",
    "timers",
    "audits",
    "settings",
    "counts",
    "vectors",
)

internal fun dataCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "app.state",
        summary = "人格、设置、计数、最新会话与向量状态",
    ) { context, _ -> appState(context) },

    DebugCommandSpec(
        name = "data.dump",
        summary = "按集合导出本地数据",
        args = listOf(
            DebugArgSpec("collections", "string[]", description = "默认全部；逗号分隔"),
            DebugArgSpec("sessionId", "string", description = "只取某个会话的消息"),
            DebugArgSpec("limit", "int", description = "默认 200"),
        ),
    ) { context, args -> dataDump(context, args) },

    DebugCommandSpec(
        name = "test.reset",
        summary = "软清空业务数据（保留设置/Key/技能）",
        args = listOf(
            DebugArgSpec("keepSettings", "bool", description = "默认 true"),
            DebugArgSpec("keepSkills", "bool", description = "默认 true"),
        ),
    ) { context, _ -> testReset(context) },

    DebugCommandSpec(
        name = "test.cleanup",
        summary = "取消通知、清 TTS 缓存",
    ) { context, _ -> testCleanup(context) },
)

private suspend fun appState(context: DebugContext): JsonObject {
    val personaRepository = context.koin.get<PersonaRepository>()
    val conversationRepository = context.koin.get<ConversationRepository>()
    val settings = context.koin.get<SettingsRepository>().settings.value
    val vector = context.koin.get<MemoryVectorIndex>()
    val latest = conversationRepository.latestSession()
    return buildJsonObject {
        put("testMode", context.testMode)
        putJsonObject("persona") {
            put("core", encode(PersonaCore.serializer(), personaRepository.core()))
            put("state", encode(DynamicState.serializer(), personaRepository.state()))
            put("growth", encode(PersonaGrowth.serializer(), personaRepository.growth()))
        }
        putJsonObject("settings") {
            put("baseUrlHost", ModelCatalog.hostOf(settings.baseUrl).orEmpty())
            put("model", settings.model)
            put("temperature", settings.temperature)
            put("thinking", settings.enableThinking)
            put("autoPlayTts", settings.autoPlayTts)
            put("hasApiKey", settings.hasApiKey)
            put("onboardingCompleted", settings.onboardingCompleted)
        }
        put("counts", counts(context))
        latest?.let { put("latestSession", encode(ChatSession.serializer(), it)) }
        putJsonObject("vectors") {
            put("state", vector.status.value.state.name)
            put("count", runCatching { vector.count() }.getOrDefault(0))
        }
    }
}

private suspend fun dataDump(context: DebugContext, args: JsonObject): JsonObject {
    val requested = args.stringListArg("collections") ?: DATA_COLLECTIONS.toList()
    val unknown = requested.filterNot { it in DATA_COLLECTIONS }
    if (unknown.isNotEmpty()) {
        throw DebugCommandException(
            code = "BAD_REQUEST",
            message = "未知集合：${unknown.joinToString()}",
            hint = "可用：${DATA_COLLECTIONS.sorted().joinToString()}",
            httpStatus = 400,
        )
    }
    val limit = (args.intArg("limit") ?: 200).coerceIn(1, 2000)
    val sessionId = args.stringArg("sessionId")
    val wanted = requested.toSet()
    val conversation = context.koin.get<ConversationRepository>()
    val memory = context.koin.get<MemoryRepository>()
    val goals = context.koin.get<GoalRepository>()
    val intentions = context.koin.get<IntentionRepository>()
    val recollections = context.koin.get<RecollectionRepository>()
    val proactive = context.koin.get<ProactiveRepository>()
    val timers = context.koin.get<TimerRepository>()
    val audits = context.koin.get<AgentAuditRepository>()
    val personaRepository = context.koin.get<PersonaRepository>()
    val vector = context.koin.get<MemoryVectorIndex>()
    return buildJsonObject {
        if ("sessions" in wanted) {
            put("sessions", listJson(ChatSession.serializer(), conversation.allSessions().take(limit)))
        }
        if ("messages" in wanted) {
            val messages = if (sessionId != null) {
                conversation.messagesFor(sessionId, limit)
            } else {
                conversation.messagesSince(0L).takeLast(limit)
            }
            put("messages", listJson(ChatMessage.serializer(), messages))
        }
        if ("memories" in wanted) {
            put("memories", listJson(MemoryItem.serializer(), memory.all().take(limit)))
        }
        if ("persona" in wanted) {
            putJsonObject("persona") {
                put("core", encode(PersonaCore.serializer(), personaRepository.core()))
                put("state", encode(DynamicState.serializer(), personaRepository.state()))
                put("growth", encode(PersonaGrowth.serializer(), personaRepository.growth()))
            }
        }
        if ("growth" in wanted) {
            put("growth", encode(PersonaGrowth.serializer(), personaRepository.growth()))
        }
        if ("intentions" in wanted) {
            put("intentions", listJson(IntentionProfile.serializer(), intentions.all().take(limit)))
        }
        if ("goals" in wanted) {
            put("goals", listJson(Goal.serializer(), goals.all().take(limit)))
        }
        if ("recollections" in wanted) {
            put("recollections", listJson(Recollection.serializer(), recollections.all().take(limit)))
        }
        if ("proactive" in wanted) {
            put("proactive", listJson(ProactiveSuggestion.serializer(), proactive.all().take(limit)))
        }
        if ("timers" in wanted) {
            put("timers", listJson(PendingTimer.serializer(), timers.all().take(limit)))
        }
        if ("audits" in wanted) {
            put("audits", listJson(AgentAuditEntry.serializer(), audits.observeRecent(limit).first()))
        }
        if ("settings" in wanted) {
            put("settings", encode(AppSettings.serializer(), context.koin.get<SettingsRepository>().settings.value))
        }
        if ("counts" in wanted) {
            put("counts", counts(context))
        }
        if ("vectors" in wanted) {
            putJsonObject("vectors") {
                put("state", vector.status.value.state.name)
                put("backend", vector.status.value.backend)
                put("dimension", vector.status.value.dimension)
                put("count", runCatching { vector.count() }.getOrDefault(0))
            }
        }
    }
}

private suspend fun counts(context: DebugContext): JsonObject {
    val conversation = context.koin.get<ConversationRepository>()
    val memory = context.koin.get<MemoryRepository>()
    val intentions = context.koin.get<IntentionRepository>()
    val goals = context.koin.get<GoalRepository>()
    val recollections = context.koin.get<RecollectionRepository>()
    val proactive = context.koin.get<ProactiveRepository>()
    val timers = context.koin.get<TimerRepository>()
    val audits = context.koin.get<AgentAuditRepository>()
    val persona = context.koin.get<PersonaRepository>()
    val vector = context.koin.get<MemoryVectorIndex>()
    return buildJsonObject {
        put("sessions", runCatching { conversation.allSessions().size }.getOrDefault(0))
        put("messages", runCatching { conversation.messagesSince(0L).size }.getOrDefault(0))
        put("memories", runCatching { memory.all().size }.getOrDefault(0))
        put("intentions", runCatching { intentions.all().size }.getOrDefault(0))
        put("goals", runCatching { goals.all().size }.getOrDefault(0))
        put("recollections", runCatching { recollections.all().size }.getOrDefault(0))
        put("proactive", runCatching { proactive.all().size }.getOrDefault(0))
        put("timers", runCatching { timers.all().size }.getOrDefault(0))
        put("audits", runCatching { audits.observeRecent(100).first().size }.getOrDefault(0))
        put("vectors", runCatching { vector.count() }.getOrDefault(0))
        put("growthVersion", runCatching { persona.growth().version }.getOrDefault(1))
    }
}

private suspend fun testReset(context: DebugContext): JsonObject {
    if (context.jobs.list().any { it.isRunning }) {
        throw DebugCommandException(
            code = "CONFLICT",
            message = "还有运行中的 job",
            hint = "先 memi jobs list / memi chat cancel <jobId>",
            httpStatus = 409,
        )
    }
    val conversation = context.koin.get<ConversationRepository>()
    val memory = context.koin.get<MemoryRepository>()
    val intentions = context.koin.get<IntentionRepository>()
    val goals = context.koin.get<GoalRepository>()
    val recollections = context.koin.get<RecollectionRepository>()
    val proactive = context.koin.get<ProactiveRepository>()
    val timers = context.koin.get<TimerRepository>()
    val audits = context.koin.get<AgentAuditRepository>()
    val persona = context.koin.get<PersonaRepository>()
    val facade = context.koin.get<AgentFacade>()
    val traces = context.koin.get<com.memi.domain.diagnostics.LlmTraceStore>()
    val diagnostics = context.koin.get<com.memi.domain.diagnostics.DiagnosticsStore>()
    val before = counts(context)
    conversation.clearAll()
    memory.clearAll()
    intentions.clearAll()
    goals.clearAll()
    recollections.clearAll()
    proactive.clearAll()
    audits.clear()
    timers.all().forEach { timer ->
        runCatching { facade.cancelTimer(timer.notificationId) }
        runCatching { timers.remove(timer.notificationId) }
    }
    persona.saveCore(DefaultPersona.create())
    persona.saveState(DynamicState())
    persona.clearGrowth()
    (facade as? com.memi.agent.core.DefaultAgentFacade)?.clearWorkingMemory()
    memory.setMaintenanceMark("memory.decay.at", 0L)
    traces.clear()
    diagnostics.clear()
    listOf("chat_images", "avatars").forEach { name ->
        File(context.app.filesDir, name).deleteRecursively()
    }
    File(context.app.cacheDir, "tts").deleteRecursively()
    NotificationManagerCompat.from(context.app).cancelAll()
    val after = counts(context)
    return buildJsonObject {
        put("before", before)
        put("after", after)
    }
}

private fun testCleanup(context: DebugContext): JsonObject {
    NotificationManagerCompat.from(context.app).cancelAll()
    File(context.app.cacheDir, "tts").deleteRecursively()
    return buildJsonObject { put("ok", true) }
}

private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement =
    debugJson.encodeToJsonElement(serializer, value)

private fun <T> listJson(serializer: KSerializer<T>, values: List<T>): JsonArray =
    buildJsonArray {
        values.forEach { add(debugJson.encodeToJsonElement(serializer, it)) }
    }
