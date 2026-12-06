package com.memi.feature.backup

import android.content.Context
import com.memi.domain.backup.BackupRestoreOptions
import com.memi.domain.backup.BackupRestoreOutcome
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.backup.UserDataBackupGateway
import com.memi.domain.diagnostics.Diagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SnapshotReason(val tag: String, val label: String) {
    CLEAR_CHAT("clear-chat", "清空对话前"),
    CLEAR_MEMORY("clear-memory", "清空记忆前"),
    BEFORE_RESTORE("before-restore", "恢复备份前"),
    ;

    companion object {
        fun fromTag(tag: String): SnapshotReason =
            entries.firstOrNull { it.tag == tag } ?: CLEAR_CHAT
    }
}

data class AutoSnapshot(
    val path: String,
    val createdAt: Long,
    val reason: SnapshotReason,
    val bytes: Long,
)

/**
 * 破坏性操作前的本机自动快照。
 *
 * 手动备份解决"换机"，自动快照解决"手滑"：清空对话/记忆、恢复外部备份之前，
 * 先用同一个备份网关往私有目录写一份，保留最近 3 份。它不进 SAF、不出设备，
 * 所以不需要额外的隐私提示。
 */
class AutoSnapshotStore(
    context: Context,
    private val gateway: UserDataBackupGateway,
    private val localDataEvents: LocalDataEvents,
) {

    private val dir = File(context.filesDir, SNAPSHOT_DIR)
    private val mutex = Mutex()
    private val _snapshots = MutableStateFlow<List<AutoSnapshot>>(emptyList())
    val snapshots: StateFlow<List<AutoSnapshot>> = _snapshots.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _snapshots.value = listSnapshots()
    }

    /** 失败不抛出：调用方只决定要不要继续原操作。 */
    suspend fun create(reason: SnapshotReason): Result<AutoSnapshot> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                dir.mkdirs()
                val now = System.currentTimeMillis()
                val file = File(dir, "auto-$now-${reason.tag}.zip")
                gateway.exportToFile(file.absolutePath).fold(
                    onSuccess = {
                        prune()
                        refresh()
                        Diagnostics.info(
                            "snapshot.created",
                            mapOf(
                                "reason" to reason.tag,
                                "bytes" to file.length().toString(),
                            ),
                        )
                        Result.success(
                            AutoSnapshot(
                                path = file.absolutePath,
                                createdAt = now,
                                reason = reason,
                                bytes = file.length(),
                            ),
                        )
                    },
                    onFailure = { error ->
                        file.delete()
                        Diagnostics.error(
                            "snapshot.failed",
                            error,
                            mapOf("reason" to reason.tag),
                        )
                        Result.failure(error)
                    },
                )
            } catch (error: Exception) {
                Diagnostics.error("snapshot.failed", error, mapOf("reason" to reason.tag))
                Result.failure(error)
            }
        }
    }

    /** 快照恢复不覆盖模型配置：用户可能刚调过温度/模型，不想被旧快照带回去。 */
    suspend fun restore(snapshot: AutoSnapshot): Result<BackupRestoreOutcome> = mutex.withLock {
        Diagnostics.info(
            "snapshot.restore.start",
            mapOf("reason" to snapshot.reason.tag, "createdAt" to snapshot.createdAt.toString()),
        )
        localDataEvents.notifyRestoreStarting()
        val result = gateway.restoreBackup(
            sourcePath = snapshot.path,
            options = BackupRestoreOptions(restoreSettings = false),
        )
        // 无论成败都重绑一次：失败也可能已经清掉了一半数据。
        localDataEvents.notifyDataRestored()
        result.fold(
            onSuccess = { outcome ->
                Diagnostics.info(
                    "snapshot.restore.done",
                    mapOf(
                        "reason" to snapshot.reason.tag,
                        "messages" to outcome.manifest.counts.messages.toString(),
                        "media" to outcome.restoredMediaFiles.toString(),
                    ),
                )
            },
            onFailure = { error ->
                Diagnostics.error("snapshot.restore.failed", error)
            },
        )
        result
    }

    private fun listSnapshots(): List<AutoSnapshot> {
        val files = runCatching {
            dir.listFiles { file -> file.isFile && file.name.startsWith("auto-") }
                ?.toList()
                .orEmpty()
        }.getOrDefault(emptyList())
        return files.mapNotNull { file ->
            val parsed = parseName(file.name) ?: return@mapNotNull null
            AutoSnapshot(
                path = file.absolutePath,
                createdAt = parsed.first,
                reason = parsed.second,
                bytes = file.length(),
            )
        }.sortedByDescending { it.createdAt }
    }

    private fun parseName(name: String): Pair<Long, SnapshotReason>? {
        if (!name.startsWith("auto-") || !name.endsWith(".zip")) return null
        val body = name.removePrefix("auto-").removeSuffix(".zip")
        val separator = body.indexOf('-')
        if (separator <= 0) return null
        val createdAt = body.substring(0, separator).toLongOrNull() ?: return null
        val reason = SnapshotReason.fromTag(body.substring(separator + 1))
        return createdAt to reason
    }

    private fun prune() {
        listSnapshots().drop(MAX_SNAPSHOTS).forEach { snapshot ->
            try {
                File(snapshot.path).delete()
            } catch (_: Exception) {
                // 多留一份旧快照不影响正确性。
            }
        }
    }

    companion object {
        const val MAX_SNAPSHOTS = 3
        private const val SNAPSHOT_DIR = "auto_snapshots"

        fun describeTime(millis: Long): String =
            SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(millis))
    }
}
