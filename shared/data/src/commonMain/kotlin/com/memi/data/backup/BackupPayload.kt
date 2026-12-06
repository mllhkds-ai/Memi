package com.memi.data.backup

import com.memi.data.decodeBlocks
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.backup.BackupCounts
import com.memi.domain.backup.BackupManifest
import com.memi.domain.model.DynamicState
import com.memi.domain.model.Goal
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.ProactiveSuggestion
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupChatSession(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val consolidatedUntil: Long = 0L,
)

@Serializable
data class BackupChatMessage(
    val id: String,
    val sessionId: String,
    val role: String,
    val content: String,
    val createdAt: Long,
    val status: String,
    val blocksJson: String = "",
    val turnId: String = "",
    val burstIndex: Int = 0,
)

@Serializable
data class BackupMemoryItem(
    val id: String,
    val layer: String,
    val category: String,
    val content: String,
    val keywordsJson: String,
    val importance: Double,
    val emotionalValence: Double,
    val createdAt: Long,
    val lastAccessedAt: Long,
    val accessCount: Long,
    val ttlAt: Long? = null,
    val status: String,
    val sessionId: String? = null,
    /** 这件事被说过/被确认过几次；旧备份没有这个字段，按 1 处理。 */
    val evidenceCount: Long = 1,
    /** 最近一次听到的时间；旧备份按创建时间补齐。 */
    val lastSeenAt: Long = 0,
)

@Serializable
data class BackupRecollection(
    val id: String,
    val title: String,
    val summary: String,
    val highlightsJson: String,
    val periodStart: Long,
    val periodEnd: Long,
    val messageCount: Long,
    val createdAt: Long,
)

/**
 * 备份中保存的应用配置；出于安全考虑，不包含 API Key 及主机绑定密钥。
 */
@Serializable
data class BackupSettings(
    val baseUrl: String,
    val model: String,
    val temperature: Float,
    val enableThinking: Boolean = false,
    val autoPlayTts: Boolean = false,
    val onboardingCompleted: Boolean = true,
)

@Serializable
data class BackupPayload(
    val formatVersion: Int = BackupManifest.CURRENT_FORMAT_VERSION,
    val exportedAt: Long,
    val personaCore: PersonaCore? = null,
    val personaState: DynamicState? = null,
    /** 人格慢变量层；旧备份没有这一层，恢复后退化成出厂值。 */
    val personaGrowth: PersonaGrowth? = null,
    val sessions: List<BackupChatSession> = emptyList(),
    val messages: List<BackupChatMessage> = emptyList(),
    val memories: List<BackupMemoryItem> = emptyList(),
    val intentions: List<IntentionProfile> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val recollections: List<BackupRecollection> = emptyList(),
    val proactiveSuggestions: List<ProactiveSuggestion> = emptyList(),
    val settings: BackupSettings? = null,
    val disabledSkillIds: List<String> = emptyList(),
    val audits: List<AgentAuditEntry> = emptyList(),
)

object BackupPayloadCodec {
    private val codec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encodeManifest(manifest: BackupManifest): String = codec.encodeToString(manifest)

    fun decodeManifest(raw: String): Result<BackupManifest> = runCatching {
        val manifest = codec.decodeFromString<BackupManifest>(raw)
        require(manifest.formatVersion in 1..BackupManifest.CURRENT_FORMAT_VERSION) {
            "备份版本过新（v${manifest.formatVersion}），请先升级 Memi 后再恢复"
        }
        manifest
    }.recoverCatching { error ->
        throw IllegalArgumentException(
            error.message?.takeIf { it.startsWith("备份版本") } ?: "备份清单无效或已损坏",
            error,
        )
    }

    fun encodePayload(payload: BackupPayload): String = codec.encodeToString(payload)

    fun decodePayload(raw: String): Result<BackupPayload> = runCatching {
        val payload = codec.decodeFromString<BackupPayload>(raw)
        require(payload.formatVersion in 1..BackupManifest.CURRENT_FORMAT_VERSION) {
            "备份版本过新（v${payload.formatVersion}），请先升级 Memi 后再恢复"
        }
        payload
    }.recoverCatching { error ->
        throw IllegalArgumentException(
            error.message?.takeIf { it.startsWith("备份版本") } ?: "备份数据格式无效或已损坏",
            error,
        )
    }

    /** 收集所有需要打包的媒体相对路径（仅限 avatars/ 与 chat_images/）。 */
    fun collectReferencedMediaPaths(
        avatarImagePath: String?,
        messages: List<BackupChatMessage>,
    ): List<String> {
        val paths = linkedSetOf<String>()
        normalizeMediaRelativePath(avatarImagePath)?.let { paths += it }
        messages.forEach { message ->
            decodeBlocks(message.blocksJson)
                .filterIsInstance<MessageBlock.Image>()
                .forEach { image ->
                    normalizeMediaRelativePath(image.path)?.let { paths += it }
                }
        }
        return paths.toList()
    }

    /** 校验并规范化相对媒体路径，拦截绝对路径、越界路径（..）及未知目录。 */
    fun normalizeMediaRelativePath(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.trim()
            .replace('\\', '/')
            .trimStart('/')
        if (normalized.isEmpty() || normalized.contains("..")) return null
        val allowed = normalized.startsWith("avatars/") || normalized.startsWith("chat_images/")
        return if (allowed) normalized else null
    }

    fun buildCounts(
        payload: BackupPayload,
        mediaCount: Int,
    ): BackupCounts = BackupCounts(
        sessions = payload.sessions.size,
        messages = payload.messages.size,
        memories = payload.memories.size,
        intentions = payload.intentions.size,
        goals = payload.goals.size,
        recollections = payload.recollections.size,
        proactiveSuggestions = payload.proactiveSuggestions.size,
        mediaFiles = mediaCount,
    )
}
