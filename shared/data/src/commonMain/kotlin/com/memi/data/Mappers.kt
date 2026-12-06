package com.memi.data

import com.memi.data.db.Chat_message
import com.memi.data.db.Chat_session
import com.memi.data.db.Goal as GoalRow
import com.memi.data.db.Intention_profile
import com.memi.data.db.Memory_item
import com.memi.data.db.Proactive_suggestion
import com.memi.data.db.Recollection as RecollectionRow
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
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
import com.memi.domain.model.MessageStatus
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.ProactiveLevel
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.ProactiveSuggestion
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal inline fun <reified T : Enum<T>> String.toEnum(default: T): T =
    enumValues<T>().firstOrNull { it.name == this } ?: default

internal fun Chat_session.toDomain(): ChatSession = ChatSession(
    id = id,
    title = title,
    createdAt = created_at,
    updatedAt = updated_at,
    consolidatedUntil = consolidated_until,
)

internal fun Chat_message.toDomain(): ChatMessage = ChatMessage(
    id = id,
    sessionId = session_id,
    role = role.toEnum(MessageRole.USER),
    content = content,
    createdAt = created_at,
    status = status.toEnum(MessageStatus.SENT),
    blocks = decodeBlocks(blocks_json),
    turnId = turn_id.ifBlank { id },
    burstIndex = burst_index.toInt(),
)

/**
 * blocks 解析失败时退回空列表，读取层会按「单个文本块」解释 content。
 * 宁可少一个贴纸，也不能因为一条脏数据让整段聊天记录打不开。
 */
internal fun decodeBlocks(raw: String): List<MessageBlock> =
    if (raw.isBlank()) {
        emptyList()
    } else {
        runCatching { json.decodeFromString<List<MessageBlock>>(raw) }.getOrDefault(emptyList())
    }

internal fun encodeBlocks(blocks: List<MessageBlock>): String =
    if (blocks.isEmpty()) "" else runCatching { json.encodeToString(blocks) }.getOrDefault("")

internal fun Memory_item.toDomain(): MemoryItem = MemoryItem(
    id = id,
    layer = layer.toEnum(MemoryLayer.SEMANTIC),
    category = category.toEnum(MemoryCategory.OTHER),
    content = content,
    keywords = runCatching {
        json.decodeFromString<List<String>>(keywords)
    }.getOrDefault(emptyList()),
    importance = importance.toFloat(),
    emotionalValence = emotional_valence.toFloat(),
    createdAt = created_at,
    lastAccessedAt = last_accessed_at,
    accessCount = access_count.toInt(),
    ttlAt = ttl_at,
    status = status.toEnum(MemoryStatus.ACTIVE),
    sessionId = session_id,
    evidenceCount = evidence_count.toInt().coerceAtLeast(1),
    // 老数据回填的是 0，退化成创建时间，别让衰减逻辑把它当成「刚听过」。
    lastSeenAt = last_seen_at.takeIf { it > 0L } ?: created_at,
)

internal fun Intention_profile.toDomain(): IntentionProfile = IntentionProfile(
    id = id,
    kind = kind.toEnum(IntentionKind.EXPLICIT),
    subject = subject,
    statement = statement,
    contexts = runCatching {
        json.decodeFromString<List<String>>(contexts)
    }.getOrDefault(emptyList()),
    confidence = confidence.toFloat(),
    evidenceCount = evidence_count.toInt(),
    firstSeenAt = first_seen_at,
    lastSeenAt = last_seen_at,
    lastVerifiedAt = last_verified_at,
    status = status.toEnum(IntentionStatus.ACTIVE),
    sourceSessionId = source_session_id,
    supersededBy = superseded_by,
)

internal fun Proactive_suggestion.toDomain(): ProactiveSuggestion = ProactiveSuggestion(
    id = id,
    kind = kind.toEnum(ProactiveKind.CALENDAR_UPCOMING),
    level = level.toEnum(ProactiveLevel.SUGGEST),
    status = status.toEnum(ProactiveStatus.PENDING),
    title = title,
    body = body,
    createdAt = created_at,
    triggerAt = trigger_at,
    eventStartAt = event_start_at,
    relatedId = related_id,
    dedupeKey = dedupe_key,
)

internal fun RecollectionRow.toDomain(): com.memi.domain.model.Recollection =
    com.memi.domain.model.Recollection(
        id = id,
        title = title,
        summary = summary,
        highlights = runCatching {
            json.decodeFromString<List<String>>(highlights)
        }.getOrDefault(emptyList()),
        periodStart = period_start,
        periodEnd = period_end,
        messageCount = message_count.toInt(),
        createdAt = created_at,
    )

internal fun GoalRow.toDomain(): com.memi.domain.model.Goal = com.memi.domain.model.Goal(
    id = id,
    title = title,
    source = source.toEnum(GoalSource.PROMISE),
    status = status.toEnum(GoalStatus.OPEN),
    createdAt = created_at,
    dueAt = due_at,
    completedAt = completed_at,
    note = note,
    sessionId = session_id,
    originalText = original_text,
)
