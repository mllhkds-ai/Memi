package com.memi.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.backup.BackupCounts
import com.memi.domain.backup.BackupPreview
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiSwitchRow
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.SoftDivider
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

private val ARCHIVE_MIME_TYPES = arrayOf(
    "application/zip",
    "application/octet-stream",
    "application/x-zip-compressed",
)

/**
 * 设置页的「备份与恢复」卡片。
 *
 * 入口在设置里而不是单独开一页：备份是低频、一次性的动作，
 * 和"清空本地数据"放在一起看，用户更容易理解"这是同一份数据的两种去向"。
 */
@Composable
fun SettingsBackupCard(viewModel: BackupViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::exportTo) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::importFrom) }

    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(5000)
            viewModel.dismissNotice()
        }
    }

    MemiCard {
        SectionTitle(
            text = "备份与恢复",
            subtitle = "数据只留在这台设备上；导出的备份是明文，存到网盘前请自己保管好。",
        )
        Spacer(Modifier.height(10.dp))
        LocalSummaryLine(state)
        Spacer(Modifier.height(4.dp))
        BackupActionRow(
            icon = Icons.Rounded.UploadFile,
            title = "导出备份",
            subtitle = "打包对话、记忆、人格、图片，位置由你选",
            enabled = !state.busy,
            onClick = { exportLauncher.launch(viewModel.suggestedFileName()) },
        )
        SoftDivider(Modifier.padding(vertical = 4.dp))
        BackupActionRow(
            icon = Icons.Rounded.Restore,
            title = "从备份恢复",
            subtitle = "会覆盖本机数据；API Key 不会随备份导出",
            enabled = !state.busy,
            onClick = { importLauncher.launch(ARCHIVE_MIME_TYPES) },
        )
        val latestSnapshot = state.snapshots.firstOrNull()
        if (latestSnapshot != null) {
            SoftDivider(Modifier.padding(vertical = 4.dp))
            AutoSnapshotRow(
                snapshot = latestSnapshot,
                count = state.snapshots.size,
                enabled = !state.busy,
                onRestore = { viewModel.requestRestoreSnapshot(latestSnapshot) },
            )
            Text(
                text = "清空数据或恢复备份前会自动留一份，只保留最近 ${AutoSnapshotStore.MAX_SNAPSHOTS} 份。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
            )
        }
        state.operation?.takeIf { it != BackupOperation.RESTORING }?.let { operation ->
            Spacer(Modifier.height(10.dp))
            InlineProgress(operation)
        }
        state.error?.let { message ->
            Spacer(Modifier.height(10.dp))
            InlineMessage(
                text = message,
                isError = true,
                onDismiss = viewModel::dismissError,
            )
        }
        state.notice?.let { message ->
            Spacer(Modifier.height(10.dp))
            InlineMessage(
                text = message,
                isError = false,
                onDismiss = viewModel::dismissNotice,
            )
        }
    }

    BackupDialogs(state = state, viewModel = viewModel)
}

/**
 * 引导页的恢复入口。
 *
 * 放在起名之前，是因为"重装"和"第一次用"在入口上长得一样：
 * 先让老用户把数据接回来，别让他先起一个名字、走完三步才发现备份没地方导入。
 */
@Composable
fun OnboardingRestoreCard(viewModel: BackupViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::importFrom) }

    Column {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Restore,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "换手机了？",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (state.operation == BackupOperation.READING) {
                            "正在读取备份…"
                        } else {
                            "从旧备份接回对话、记忆和人格"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = { importLauncher.launch(ARCHIVE_MIME_TYPES) },
                    enabled = !state.busy,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text("从备份恢复", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        state.error?.let { message ->
            Spacer(Modifier.height(6.dp))
            InlineMessage(text = message, isError = true, onDismiss = viewModel::dismissError)
        }
    }

    BackupDialogs(state = state, viewModel = viewModel)
}

@Composable
private fun LocalSummaryLine(state: BackupUiState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Rounded.Storage,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "本机数据",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = state.summary?.let { summary ->
                    "${summary.personaName} · ${summary.counts.describeFull()}"
                } ?: "正在统计…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun AutoSnapshotRow(
    snapshot: AutoSnapshot,
    count: Int,
    enabled: Boolean,
    onRestore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onRestore)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.History,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.secondary.copy(
                alpha = if (enabled) 1f else MemiTextAlpha.Tertiary,
            ),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "自动快照",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(
                    alpha = if (enabled) 1f else MemiTextAlpha.Tertiary,
                ),
            )
            Text(
                text = "${snapshot.reason.label} · ${AutoSnapshotStore.describeTime(snapshot.createdAt)}" +
                    if (count > 1) " · 共 $count 份" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onRestore, enabled = enabled) {
            Text("恢复", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun BackupActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentAlpha = if (enabled) 1f else MemiTextAlpha.Tertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
        )
    }
}

@Composable
private fun InlineProgress(operation: BackupOperation) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = when (operation) {
                BackupOperation.EXPORTING -> "正在打包，数据多时需要一会儿…"
                BackupOperation.READING -> "正在读取备份…"
                BackupOperation.RESTORING -> "正在恢复…"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InlineMessage(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit,
) {
    val color = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.secondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color.copy(alpha = 0.08f),
                RoundedCornerShape(12.dp),
            )
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = color,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onDismiss,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text("知道了", style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

@Composable
private fun BackupDialogs(state: BackupUiState, viewModel: BackupViewModel) {
    state.preview?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPreview,
            title = { Text("恢复这份备份？") },
            text = {
                PreviewContent(
                    preview = preview,
                    restoreSettings = state.restoreSettings,
                    onRestoreSettingsChange = viewModel::setRestoreSettings,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRestore) {
                    Text("覆盖并恢复", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPreview) { Text("取消") }
            },
        )
    }

    if (state.operation == BackupOperation.RESTORING) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在恢复…") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            text = "正在写回对话、记忆和人格",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "请暂时不要离开这一页",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {},
        )
    }

    state.pendingSnapshot?.let { snapshot ->
        AlertDialog(
            onDismissRequest = viewModel::dismissRestoreSnapshot,
            title = { Text("恢复到自动快照？") },
            text = {
                Text(
                    "会把本机数据恢复到 ${AutoSnapshotStore.describeTime(snapshot.createdAt)}" +
                        "（${snapshot.reason.label}）的状态。当前数据会被覆盖，" +
                        "模型配置不会改变。",
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRestoreSnapshot) {
                    Text("恢复", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissRestoreSnapshot) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PreviewContent(
    preview: BackupPreview,
    restoreSettings: Boolean,
    onRestoreSettingsChange: (Boolean) -> Unit,
) {
    val manifest = preview.manifest
    Column(
        modifier = Modifier
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = "${manifest.personaName} · 亲密度 ${manifest.intimacy}/100",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "导出于 ${formatBackupTime(manifest.exportedAt)}" +
                if (manifest.appVersion.isNotBlank()) " · Memi ${manifest.appVersion}" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = manifest.counts.describeFull(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
                    RoundedCornerShape(12.dp),
                )
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.error, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "恢复会覆盖本机当前的对话、记忆、人格和图片，且无法撤销。" +
                    "API Key 不在备份里：换机后需要重新填一次，同一台设备上已有的 Key 不会被改掉。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        MemiSwitchRow(
            title = "同时恢复模型配置",
            subtitle = "地址、模型、温度与朗读开关；可关掉，只恢复数据",
            checked = restoreSettings,
            onCheckedChange = onRestoreSettingsChange,
        )
    }
}

private fun BackupCounts.describeFull(): String {
    val parts = buildList {
        if (sessions > 0) add("$sessions 段对话")
        if (messages > 0) add("$messages 条消息")
        if (memories > 0) add("$memories 条记忆")
        if (intentions > 0) add("$intentions 条偏好")
        if (goals > 0) add("$goals 个目标")
        if (recollections > 0) add("$recollections 段回忆")
        if (mediaFiles > 0) add("$mediaFiles 张图片")
    }
    return if (parts.isEmpty()) "没有可备份的数据" else parts.joinToString(" · ")
}

private fun formatBackupTime(millis: Long): String =
    SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(millis))
