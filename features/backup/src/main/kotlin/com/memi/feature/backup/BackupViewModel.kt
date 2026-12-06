package com.memi.feature.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.backup.BackupCounts
import com.memi.domain.backup.BackupPreview
import com.memi.domain.backup.BackupRestoreOptions
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.backup.LocalDataSummary
import com.memi.domain.backup.UserDataBackupGateway
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BackupOperation {
    EXPORTING,
    READING,
    RESTORING,
}

data class BackupUiState(
    val summary: LocalDataSummary? = null,
    val operation: BackupOperation? = null,
    /** 已选文件并校验通过，等待用户确认覆盖。 */
    val preview: BackupPreview? = null,
    val restoreSettings: Boolean = true,
    val snapshots: List<AutoSnapshot> = emptyList(),
    val pendingSnapshot: AutoSnapshot? = null,
    val notice: String? = null,
    val error: String? = null,
) {
    val busy: Boolean
        get() = operation != null
}

/**
 * 设置页与引导页共用的一套备份状态机。
 *
 * 两边只在入口形态上不同（一张数据卡 / 一条恢复横幅），
 * 选文件、校验、预览确认、恢复和错误提示都走同一份实现，
 * 避免两条路径的提示文案和安全检查各写一遍、慢慢漂移。
 */
class BackupViewModel(
    private val gateway: UserDataBackupGateway,
    private val documentStore: BackupDocumentStore,
    private val localDataEvents: LocalDataEvents,
    private val autoSnapshotStore: AutoSnapshotStore? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private var pendingRestoreFile: File? = null

    init {
        refreshSummary()
        viewModelScope.launch {
            autoSnapshotStore?.snapshots?.collect { snapshots ->
                _uiState.update { it.copy(snapshots = snapshots) }
            }
        }
    }

    fun suggestedFileName(): String = documentStore.suggestedFileName()

    fun refreshSummary() {
        viewModelScope.launch {
            try {
                val summary = gateway.localSummary()
                _uiState.update { it.copy(summary = summary) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 统计失败不影响导出/恢复入口，保持"正在统计…"即可。
            }
        }
    }

    fun exportTo(uri: Uri) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(operation = BackupOperation.EXPORTING, error = null, notice = null)
            }
            val temp = documentStore.newTempFile("export")
            try {
                gateway.exportToFile(temp.absolutePath).fold(
                    onSuccess = { manifest ->
                        val displayName = documentStore.displayName(uri) ?: "备份文件"
                        val copied = documentStore.copyFromTemp(temp, uri)
                        _uiState.update {
                            if (copied) {
                                it.copy(
                                    operation = null,
                                    notice = "已导出「$displayName」：${manifest.counts.describeShort()}",
                                )
                            } else {
                                it.copy(
                                    operation = null,
                                    error = "备份已经打包好，但写入所选位置失败。换一个位置再试一次。",
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(operation = null, error = "导出失败：${error.readable()}")
                        }
                    },
                )
            } finally {
                documentStore.discard(temp)
            }
        }
    }

    fun importFrom(uri: Uri) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    operation = BackupOperation.READING,
                    error = null,
                    notice = null,
                    preview = null,
                )
            }
            documentStore.copyToTemp(uri).fold(
                onSuccess = { file ->
                    gateway.inspectBackup(file.absolutePath).fold(
                        onSuccess = { preview ->
                            documentStore.discard(pendingRestoreFile)
                            pendingRestoreFile = file
                            _uiState.update {
                                it.copy(operation = null, preview = preview, restoreSettings = true)
                            }
                        },
                        onFailure = { error ->
                            documentStore.discard(file)
                            _uiState.update {
                                it.copy(
                                    operation = null,
                                    error = "这个文件不是有效的 Memi 备份：${error.readable()}",
                                )
                            }
                        },
                    )
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(operation = null, error = "读取文件失败：${error.readable()}")
                    }
                },
            )
        }
    }

    fun setRestoreSettings(enabled: Boolean) {
        _uiState.update { it.copy(restoreSettings = enabled) }
    }

    fun confirmRestore() {
        val state = _uiState.value
        val file = pendingRestoreFile ?: return
        if (state.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    operation = BackupOperation.RESTORING,
                    preview = null,
                    error = null,
                    notice = null,
                )
            }
            // 先让 Chat 停下手上的流式回复，避免恢复过程中又往清空的库里写消息。
            localDataEvents.notifyRestoreStarting()
            // 覆盖前先留一份当前状态：恢复错文件时还能找回来。
            // 全新安装（引导页恢复）没有本地数据，不必写一份空快照。
            val snapshot = if (state.summary?.counts?.isEmpty != true) {
                autoSnapshotStore?.create(SnapshotReason.BEFORE_RESTORE)
            } else {
                null
            }
            if (snapshot != null && snapshot.isFailure) {
                localDataEvents.notifyDataRestored()
                pendingRestoreFile = null
                documentStore.discard(file)
                _uiState.update {
                    it.copy(
                        operation = null,
                        error = "没法先保存当前数据的自动快照（存储不足？），恢复已取消：" +
                            (snapshot.exceptionOrNull()?.message ?: "未知错误"),
                    )
                }
                return@launch
            }
            val result = gateway.restoreBackup(
                sourcePath = file.absolutePath,
                options = BackupRestoreOptions(restoreSettings = state.restoreSettings),
            )
            pendingRestoreFile = null
            documentStore.discard(file)
            result.fold(
                onSuccess = { outcome ->
                    localDataEvents.notifyDataRestored()
                    _uiState.update {
                        it.copy(
                            operation = null,
                            notice = "恢复完成：${outcome.manifest.counts.describeShort()}",
                        )
                    }
                    refreshSummary()
                },
                onFailure = { error ->
                    // 失败也可能已经清了一半数据；让 Chat 重新对账，别抱着旧 sessionId。
                    localDataEvents.notifyDataRestored()
                    _uiState.update {
                        it.copy(operation = null, error = "恢复失败：${error.readable()}")
                    }
                },
            )
        }
    }

    fun dismissPreview() {
        _uiState.update { it.copy(preview = null) }
        documentStore.discard(pendingRestoreFile)
        pendingRestoreFile = null
    }

    fun requestRestoreSnapshot(snapshot: AutoSnapshot) {
        _uiState.update { it.copy(pendingSnapshot = snapshot, error = null) }
    }

    fun dismissRestoreSnapshot() {
        _uiState.update { it.copy(pendingSnapshot = null) }
    }

    fun confirmRestoreSnapshot() {
        val snapshot = _uiState.value.pendingSnapshot ?: return
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    operation = BackupOperation.RESTORING,
                    pendingSnapshot = null,
                    error = null,
                    notice = null,
                )
            }
            val result = autoSnapshotStore?.restore(snapshot)
                ?: Result.failure(IllegalStateException("自动快照不可用"))
            result.fold(
                onSuccess = { outcome ->
                    _uiState.update {
                        it.copy(
                            operation = null,
                            notice = "已恢复到 ${AutoSnapshotStore.describeTime(snapshot.createdAt)} 的快照：" +
                                outcome.manifest.counts.describeShort(),
                        )
                    }
                    refreshSummary()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(operation = null, error = "恢复快照失败：${error.readable()}")
                    }
                },
            )
        }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    override fun onCleared() {
        documentStore.discard(pendingRestoreFile)
        pendingRestoreFile = null
        super.onCleared()
    }

    private fun Throwable.readable(): String =
        message?.takeIf { it.isNotBlank() } ?: "未知错误"
}

internal fun BackupCounts.describeShort(): String {
    val parts = buildList {
        if (sessions > 0) add("$sessions 段对话")
        if (messages > 0) add("$messages 条消息")
        if (memories > 0) add("$memories 条记忆")
        if (intentions > 0) add("$intentions 条偏好")
        if (goals > 0) add("$goals 个目标")
        if (recollections > 0) add("$recollections 段回忆")
        if (mediaFiles > 0) add("$mediaFiles 张图片")
    }
    return if (parts.isEmpty()) "人格设定" else parts.joinToString("、")
}
