package com.memi.data.backup

import com.memi.domain.backup.BackupManifest
import com.memi.domain.backup.BackupPreview
import com.memi.domain.backup.BackupRestoreOptions
import com.memi.domain.backup.BackupRestoreOutcome
import com.memi.domain.backup.LocalDataSummary
import com.memi.domain.backup.UserDataBackupGateway
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaDraft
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android 端的备份实现。
 *
 * 边界很窄：读写压缩包与私有目录，数据全部走既有仓库，
 * 不直接碰 SQLDelight，也不依赖 Activity / SAF——文件选择由 UI 层完成，
 * 这里只认一个临时文件路径，方便测试与以后复用到别的入口。
 */
class AndroidUserDataBackupGateway(
    private val filesDir: File,
    private val appVersion: String,
    private val allSkillIds: Collection<String>,
    private val conversationRepository: ConversationRepository,
    private val personaRepository: PersonaRepository,
    private val memoryRepository: MemoryRepository,
    private val intentionRepository: IntentionRepository,
    private val goalRepository: GoalRepository,
    private val recollectionRepository: RecollectionRepository,
    private val proactiveRepository: ProactiveRepository,
    private val settingsRepository: SettingsRepository,
    private val skillSettingsRepository: SkillSettingsRepository,
    private val auditRepository: AgentAuditRepository,
) : UserDataBackupGateway {

    /** 恢复会清空并重写全部本地数据；并发点两次"确认恢复"不能交错执行。 */
    private val restoreMutex = Mutex()

    override suspend fun localSummary(): LocalDataSummary = withContext(Dispatchers.IO) {
        val snapshot = snapshot()
        val payload = snapshot.toPayload(System.currentTimeMillis())
        val media = collectMedia(payload)
        LocalDataSummary(
            personaName = snapshot.personaCore.name,
            counts = BackupPayloadCodec.buildCounts(payload, media.size),
        )
    }

    override suspend fun exportToFile(targetPath: String): Result<BackupManifest> {
        val startedAt = System.currentTimeMillis()
        val result = ioResult {
            val now = System.currentTimeMillis()
            val snapshot = snapshot()
            val payload = snapshot.toPayload(now)
            val media = collectMedia(payload)
            val manifest = BackupManifest(
                formatVersion = BackupManifest.CURRENT_FORMAT_VERSION,
                appVersion = appVersion,
                exportedAt = now,
                personaName = snapshot.personaCore.name.ifBlank { PersonaDraft.DEFAULT_NAME },
                intimacy = snapshot.personaState.intimacy,
                counts = BackupPayloadCodec.buildCounts(payload, media.size),
            )
            if (targetPath.isBlank()) throw IllegalArgumentException("没有选择保存位置")
            BackupArchive.write(File(targetPath), manifest, payload, media).getOrThrow()
            manifest
        }
        result.onSuccess { manifest ->
            Diagnostics.info(
                "backup.export",
                mapOf(
                    "messages" to manifest.counts.messages.toString(),
                    "memories" to manifest.counts.memories.toString(),
                    "media" to manifest.counts.mediaFiles.toString(),
                    "durationMs" to (System.currentTimeMillis() - startedAt).toString(),
                ),
            )
        }.onFailure { error ->
            Diagnostics.error(
                "backup.export.failed",
                error,
                mapOf("durationMs" to (System.currentTimeMillis() - startedAt).toString()),
            )
        }
        return result
    }

    override suspend fun inspectBackup(sourcePath: String): Result<BackupPreview> = ioResult {
        if (sourcePath.isBlank()) throw IllegalArgumentException("没有选择备份文件")
        val manifest = BackupArchive.readManifest(File(sourcePath)).getOrThrow()
        Diagnostics.info(
            "backup.inspect",
            mapOf(
                "messages" to manifest.counts.messages.toString(),
                "formatVersion" to manifest.formatVersion.toString(),
            ),
        )
        BackupPreview(sourcePath = sourcePath, manifest = manifest)
    }

    override suspend fun restoreBackup(
        sourcePath: String,
        options: BackupRestoreOptions,
    ): Result<BackupRestoreOutcome> {
        val startedAt = System.currentTimeMillis()
        Diagnostics.info(
            "backup.restore.start",
            mapOf("restoreSettings" to options.restoreSettings.toString()),
        )
        val result = try {
            restoreMutex.withLock {
                withContext(Dispatchers.IO) { restore(sourcePath, options) }
            }.let { Result.success(it) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
        result.onSuccess { outcome ->
            Diagnostics.info(
                "backup.restore.done",
                mapOf(
                    "messages" to outcome.manifest.counts.messages.toString(),
                    "memories" to outcome.indexedMemories.toString(),
                    "media" to outcome.restoredMediaFiles.toString(),
                    "durationMs" to (System.currentTimeMillis() - startedAt).toString(),
                ),
            )
        }.onFailure { error ->
            Diagnostics.error(
                "backup.restore.failed",
                error,
                mapOf("durationMs" to (System.currentTimeMillis() - startedAt).toString()),
            )
        }
        return result
    }

    private suspend fun restore(
        sourcePath: String,
        options: BackupRestoreOptions,
    ): BackupRestoreOutcome {
        if (sourcePath.isBlank()) throw IllegalArgumentException("没有选择备份文件")
        BackupArchive.openForRestore(File(sourcePath)).getOrThrow().use { archive ->
            val payload = archive.payload
            val staging = File(filesDir, STAGING_DIR)
            staging.deleteRecursively()
            if (!staging.mkdirs() && !staging.isDirectory) {
                throw IllegalStateException("没有空间准备恢复，请清理存储后再试")
            }
            try {
                // 先解压到临时目录：解压失败时本地数据还没动。
                val restoredMedia = archive.extractMedia(staging)
                val indexedMemories = applyPayload(payload, options)
                installMedia(staging)
                // 引导页靠这个开关切到主界面；放在全部数据与图片落位之后再置位，
                // 避免主界面在恢复还没完成时就先创建会话。
                settingsRepository.setOnboardingCompleted(true)
                return BackupRestoreOutcome(
                    manifest = archive.manifest,
                    restoredMediaFiles = restoredMedia,
                    indexedMemories = indexedMemories,
                )
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private suspend fun applyPayload(
        payload: BackupPayload,
        options: BackupRestoreOptions,
    ): Int {
        // 1. 清空：会话、记忆（连带向量索引）、意图、目标、回忆、主动队列、技能审计。
        conversationRepository.clearAll()
        memoryRepository.clearAll()
        intentionRepository.clearAll()
        goalRepository.clearAll()
        recollectionRepository.clearAll()
        proactiveRepository.clearAll()

        // 2. 人格与动态状态。备份里没有时退回默认，保证不会残留上一份人格。
        personaRepository.saveCore(payload.personaCore ?: DefaultPersona.create())
        personaRepository.saveState(payload.personaState ?: DynamicState())
        // 慢变量层单独恢复：旧备份没有这一层，清掉本机的成长，避免与新人格对不上。
        personaRepository.clearGrowth()
        payload.personaGrowth?.let { growth ->
            personaRepository.saveGrowth(growth, reason = "从备份里回来的样子")
        }

        // 3. 模型配置（可选）。API Key 不在备份里，也永远不覆盖本机已有的 Key。
        if (options.restoreSettings) {
            payload.settings?.let { settings ->
                settingsRepository.updateConfig(
                    baseUrl = settings.baseUrl,
                    model = settings.model,
                    temperature = settings.temperature,
                    enableThinking = settings.enableThinking,
                )
                settingsRepository.setAutoPlayTts(settings.autoPlayTts)
            }
        }

        skillSettingsRepository.replaceDisabled(payload.disabledSkillIds.toSet())
        auditRepository.replaceAll(payload.audits)

        // 4. 会话与消息：保留原 id，图片路径与动作卡才找得到归属。
        val sessions = payload.sessions.map { it.toDomain() }.distinctBy { it.id }
        val sessionIds = sessions.map { it.id }.toSet()
        val messages = payload.messages
            .mapNotNull { it.toDomain() }
            .filter { it.sessionId in sessionIds }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        conversationRepository.replaceAll(sessions, messages)

        // 5. 其余结构化数据。
        payload.intentions.forEach { intentionRepository.upsert(it) }
        payload.goals.forEach { goalRepository.insert(it) }
        payload.recollections.mapNotNull { it.toDomain() }.forEach { recollectionRepository.insert(it) }
        payload.proactiveSuggestions.forEach { proactiveRepository.insert(it) }

        var indexedMemories = 0
        payload.memories.mapNotNull { it.toDomain() }.forEach { item ->
            try {
                memoryRepository.insert(item)
                indexedMemories++
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 单条坏记忆不拖垮整次恢复；其余数据已经落库。
            }
        }
        return indexedMemories
    }

    /** 把临时目录里的图片换到 filesDir；旧图先删，保证恢复后的图片集合与备份一致。 */
    private fun installMedia(staging: File) {
        MEDIA_DIRS.forEach { dirName ->
            val target = File(filesDir, dirName)
            target.deleteRecursively()
            val fresh = File(staging, dirName)
            if (!fresh.isDirectory) return@forEach
            if (!fresh.renameTo(target)) {
                target.mkdirs()
                fresh.copyRecursively(target, overwrite = true)
            }
        }
    }

    private suspend fun snapshot(): BackupSnapshot {
        val personaCore = personaRepository.core()
        val settings = settingsRepository.settings.value
        val enabledSkills = skillSettingsRepository.enabledSkillIds.value
        return BackupSnapshot(
            personaCore = personaCore,
            personaState = personaRepository.state(),
            personaGrowth = personaRepository.growth(),
            sessions = conversationRepository.allSessions(),
            messages = conversationRepository.messagesSince(0L),
            memories = memoryRepository.all(),
            intentions = intentionRepository.all(),
            goals = goalRepository.all(),
            recollections = recollectionRepository.all(),
            proactiveSuggestions = proactiveRepository.all(),
            settings = BackupSettings(
                baseUrl = settings.baseUrl,
                model = settings.model,
                temperature = settings.temperature,
                enableThinking = settings.enableThinking,
                autoPlayTts = settings.autoPlayTts,
                onboardingCompleted = settings.onboardingCompleted,
            ),
            disabledSkillIds = allSkillIds.filterNot { it in enabledSkills }.sorted(),
            audits = auditRepository.observeRecent(MAX_AUDITED_ENTRIES).first(),
        )
    }

    private fun collectMedia(payload: BackupPayload): Map<String, File> {
        val paths = BackupPayloadCodec.collectReferencedMediaPaths(
            avatarImagePath = payload.personaCore?.avatarImagePath,
            messages = payload.messages,
        )
        return buildMap {
            paths.forEach { path ->
                val file = File(filesDir, path)
                if (file.isFile && file.length() > 0L) put(path, file)
            }
        }
    }

    private suspend fun <T> ioResult(block: suspend () -> T): Result<T> = try {
        withContext(Dispatchers.IO) { Result.success(block()) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    private companion object {
        const val STAGING_DIR = ".backup_restore_staging"
        const val MAX_AUDITED_ENTRIES = 100
        val MEDIA_DIRS = listOf("avatars", "chat_images")
    }
}
