package com.memi.domain.backup

import kotlinx.serialization.Serializable

/**
 * 备份包内的分项数量统计，用于在导出提示和导入前预览弹窗里直观展示。
 */
@Serializable
data class BackupCounts(
    val sessions: Int = 0,
    val messages: Int = 0,
    val memories: Int = 0,
    val intentions: Int = 0,
    val goals: Int = 0,
    val recollections: Int = 0,
    val proactiveSuggestions: Int = 0,
    val mediaFiles: Int = 0,
) {
    val isEmpty: Boolean
        get() = messages == 0 &&
            memories == 0 &&
            intentions == 0 &&
            goals == 0 &&
            recollections == 0 &&
            mediaFiles == 0
}

/**
 * 备份清单元数据（对应压缩包根部的 manifest.json）。
 */
@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersion: String = "",
    val exportedAt: Long,
    val personaName: String,
    val intimacy: Int = 0,
    val counts: BackupCounts = BackupCounts(),
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

/** 当前设备上的本地数据概览。 */
data class LocalDataSummary(
    val personaName: String,
    val counts: BackupCounts,
)

/** 选定备份文件后、正式覆盖恢复前的预览信息。 */
data class BackupPreview(
    val sourcePath: String,
    val manifest: BackupManifest,
)

/** 导入选项：API Key 出于安全考虑永不随备份导出，本机已有 Key 始终保留。 */
data class BackupRestoreOptions(
    val restoreSettings: Boolean = true,
)

data class BackupRestoreOutcome(
    val manifest: BackupManifest,
    val restoredMediaFiles: Int,
    val indexedMemories: Int,
)

/**
 * 本地用户数据导出 / 校验 / 恢复边界。
 *
 * 使用平台无关的临时文件路径做中转，保持 `shared:domain` 纯 Kotlin 多平台实现，
 * 由上层通过 SAF 与系统文件选择器对接。
 */
interface UserDataBackupGateway {
    suspend fun localSummary(): LocalDataSummary

    suspend fun exportToFile(targetPath: String): Result<BackupManifest>

    suspend fun inspectBackup(sourcePath: String): Result<BackupPreview>

    suspend fun restoreBackup(
        sourcePath: String,
        options: BackupRestoreOptions = BackupRestoreOptions(),
    ): Result<BackupRestoreOutcome>
}
