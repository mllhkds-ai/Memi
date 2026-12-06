package com.memi.data.backup

import com.memi.data.decodeBlocks
import com.memi.data.encodeBlocks
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.Goal
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.MessageRole
import com.memi.domain.model.MessageStatus
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.Recollection
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 域模型 ⇄ 备份 DTO。
 *
 * 备份格式刻意与数据库列名解耦：以后改表结构不会悄悄改掉备份格式，
 * 旧备份也只需要在这里补一次兼容。
 */

internal fun ChatSession.toBackup(): BackupChatSession = BackupChatSession(
    id = id,
    title = title,
    createdAt = createdAt,
    updatedAt = updatedAt,
    consolidatedUntil = consolidatedUntil,
)

internal fun BackupChatSession.toDomain(): ChatSession = ChatSession(
    id = id,
    title = title,
    createdAt = createdAt,
    updatedAt = updatedAt,
    consolidatedUntil = consolidatedUntil,
)

internal fun ChatMessage.toBackup(): BackupChatMessage = BackupChatMessage(
    id = id,
    sessionId = sessionId,
    role = role.name,
    content = content,
    createdAt = createdAt,
    status = status.name,
    blocksJson = encodeBlocks(blocks),
    turnId = turnId,
    burstIndex = burstIndex,
)

internal fun BackupChatMessage.toDomain(): ChatMessage? {
    if (id.isBlank() || sessionId.isBlank()) return null
    return ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role.enumOrDefault(MessageRole.USER),
        content = content,
        createdAt = createdAt,
        status = status.enumOrDefault(MessageStatus.SENT),
        blocks = decodeBlocks(blocksJson),
        turnId = turnId.ifBlank { id },
        burstIndex = burstIndex,
    )
}

internal fun MemoryItem.toBackup(): BackupMemoryItem = BackupMemoryItem(
    id = id,
    layer = layer.name,
    category = category.name,
    content = content,
    keywordsJson = keywordsJson(),
    importance = importance.toDouble(),
    emotionalValence = emotionalValence.toDouble(),
    createdAt = createdAt,
    lastAccessedAt = lastAccessedAt,
    accessCount = accessCount.toLong(),
    ttlAt = ttlAt,
    status = status.name,
    sessionId = sessionId,
    evidenceCount = evidenceCount.toLong(),
    lastSeenAt = lastSeenAt,
)

internal fun BackupMemoryItem.toDomain(): MemoryItem? {
    if (id.isBlank() || content.isBlank()) return null
    return MemoryItem(
        id = id,
        layer = layer.enumOrDefault(MemoryLayer.SEMANTIC),
        category = category.enumOrDefault(MemoryCategory.OTHER),
        content = content,
        keywords = decodeStringList(keywordsJson),
        importance = importance.toFloat(),
        emotionalValence = emotionalValence.toFloat(),
        createdAt = createdAt,
        lastAccessedAt = lastAccessedAt,
        accessCount = accessCount.toInt(),
        ttlAt = ttlAt,
        status = status.enumOrDefault(MemoryStatus.ACTIVE),
        sessionId = sessionId,
        evidenceCount = evidenceCount.toInt().coerceAtLeast(1),
        lastSeenAt = if (lastSeenAt > 0L) lastSeenAt else createdAt,
    )
}

internal fun Recollection.toBackup(): BackupRecollection = BackupRecollection(
    id = id,
    title = title,
    summary = summary,
    highlightsJson = encodeStringList(highlights),
    periodStart = periodStart,
    periodEnd = periodEnd,
    messageCount = messageCount.toLong(),
    createdAt = createdAt,
)

internal fun BackupRecollection.toDomain(): Recollection? {
    if (id.isBlank() || title.isBlank()) return null
    return Recollection(
        id = id,
        title = title,
        summary = summary,
        highlights = decodeStringList(highlightsJson),
        periodStart = periodStart,
        periodEnd = periodEnd,
        messageCount = messageCount.toInt(),
        createdAt = createdAt,
    )
}

// 内容与数据层 Mappers 里的 JSON 读写保持一致；单独放在这里是为了让备份格式
// 不依赖数据库行类型，测试也能直接构造 DTO。
private val backupJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private val stringListSerializer = ListSerializer(String.serializer())

private fun MemoryItem.keywordsJson(): String =
    backupJson.encodeToString(stringListSerializer, keywords)

private fun encodeStringList(values: List<String>): String =
    backupJson.encodeToString(stringListSerializer, values)

private fun decodeStringList(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        backupJson.decodeFromString(stringListSerializer, raw)
    }.getOrDefault(emptyList())
}

internal inline fun <reified T : Enum<T>> String.enumOrDefault(default: T): T =
    enumValues<T>().firstOrNull { it.name == this } ?: default

/** 一个备份所需的全部域数据，导出时一次读出，避免边读边写导致前后不一致。 */
internal data class BackupSnapshot(
    val personaCore: PersonaCore,
    val personaState: com.memi.domain.model.DynamicState,
    val personaGrowth: com.memi.domain.model.PersonaGrowth = com.memi.domain.model.PersonaGrowth.default(),
    val sessions: List<ChatSession>,
    val messages: List<ChatMessage>,
    val memories: List<MemoryItem>,
    val intentions: List<IntentionProfile>,
    val goals: List<Goal>,
    val recollections: List<Recollection>,
    val proactiveSuggestions: List<ProactiveSuggestion>,
    val settings: BackupSettings,
    val disabledSkillIds: List<String>,
    val audits: List<com.memi.domain.audit.AgentAuditEntry>,
) {
    fun toPayload(exportedAt: Long): BackupPayload = BackupPayload(
        exportedAt = exportedAt,
        personaCore = personaCore,
        personaState = personaState,
        personaGrowth = personaGrowth,
        sessions = sessions.map { it.toBackup() },
        messages = messages.map { it.toBackup() },
        memories = memories.map { it.toBackup() },
        intentions = intentions,
        goals = goals,
        recollections = recollections.map { it.toBackup() },
        proactiveSuggestions = proactiveSuggestions,
        settings = settings,
        disabledSkillIds = disabledSkillIds,
        audits = audits,
    )
}
