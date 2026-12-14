package com.memi.feature.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.diagnostics.DebugEnvironment
import com.memi.domain.diagnostics.DiagnosticEntry
import com.memi.domain.diagnostics.DiagnosticLevel
import com.memi.domain.diagnostics.LlmTraceMessage
import com.memi.domain.diagnostics.LlmTurnTrace
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MessageProjection
import com.memi.domain.repository.VectorIndexState
import com.memi.domain.repository.VectorIndexStatus
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiSwitchRow
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.SoftDivider
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

@Composable
fun DebugRoute(
    onBack: () -> Unit,
    viewModel: DebugViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.exportedFile) {
        val path = state.exportedFile ?: return@LaunchedEffect
        shareDiagnostics(context, path)
        viewModel.consumeExportedFile()
    }
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(3500)
            viewModel.dismissNotice()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            delay(6000)
            viewModel.dismissError()
        }
    }
    BackHandler(enabled = state.selectedTrace != null) { viewModel.closeTrace() }

    DebugScreen(
        state = state,
        onBack = onBack,
        onRefresh = viewModel::refreshCounts,
        onExport = viewModel::requestExport,
        onSelectTrace = viewModel::selectTrace,
        onCloseTrace = viewModel::closeTrace,
        onReplayTemperature = viewModel::setReplayTemperature,
        onReplay = viewModel::replaySelected,
        onLogLevel = viewModel::setLogLevel,
        onLogQuery = viewModel::setLogQuery,
        onClearLogs = viewModel::clearLogs,
        onClearCrash = viewModel::clearCrash,
        onRebuildVectors = viewModel::rebuildVectors,
        onDismissExport = viewModel::dismissExport,
        onToggleIncludeTraces = viewModel::setIncludeTraces,
        onConfirmExport = viewModel::confirmExport,
        onDismissNotice = viewModel::dismissNotice,
        onDismissError = viewModel::dismissError,
    )
}

@Composable
private fun DebugScreen(
    state: DebugUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
    onSelectTrace: (LlmTurnTrace) -> Unit,
    onCloseTrace: () -> Unit,
    onReplayTemperature: (Float) -> Unit,
    onReplay: () -> Unit,
    onLogLevel: (DiagnosticLevel?) -> Unit,
    onLogQuery: (String) -> Unit,
    onClearLogs: () -> Unit,
    onClearCrash: () -> Unit,
    onRebuildVectors: () -> Unit,
    onDismissExport: () -> Unit,
    onToggleIncludeTraces: (Boolean) -> Unit,
    onConfirmExport: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissError: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        DebugTopBar(
            onBack = onBack,
            onRefresh = onRefresh,
            onExport = onExport,
            exporting = state.exporting,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = MemiDimens.ScreenGutter,
                end = MemiDimens.ScreenGutter,
                top = 10.dp,
                bottom = MemiDimens.ActionBarClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap),
        ) {
            state.notice?.let { message ->
                item(key = "notice") {
                    InlineLine(message = message, isError = false, onDismiss = onDismissNotice)
                }
            }
            state.error?.let { message ->
                item(key = "error") {
                    InlineLine(message = message, isError = true, onDismiss = onDismissError)
                }
            }

            item(key = "environment") { EnvironmentCard(state.environment) }

            state.crash?.let { crash ->
                item(key = "crash") {
                    CrashCard(crash = crash, onExport = onExport, onClear = onClearCrash)
                }
            }

            item(key = "handfeel") {
                HandFeelCard(
                    state = state,
                    onSelectTrace = onSelectTrace,
                )
            }

            item(key = "logs") {
                LogsCard(
                    state = state,
                    onLogLevel = onLogLevel,
                    onLogQuery = onLogQuery,
                    onClear = onClearLogs,
                )
            }

            item(key = "data") { DataCard(state) }

            item(key = "actions") {
                ActionsCard(
                    onExport = onExport,
                    onRebuildVectors = onRebuildVectors,
                )
            }
        }
    }

    state.selectedTrace?.let { trace ->
        val traceKey = trace.traceId?.take(16)
        val relatedLogs = if (traceKey == null) {
            emptyList()
        } else {
            state.logs
                .filter { entry -> entry.attributes["trace"] == traceKey }
                .sortedBy { it.timestamp }
        }
        TraceDetailDialog(
            trace = trace,
            messages = state.selectedMessages,
            relatedLogs = relatedLogs,
            replayTemperature = state.replayTemperature,
            replay = state.replay,
            onClose = onCloseTrace,
            onReplayTemperature = onReplayTemperature,
            onReplay = onReplay,
        )
    }

    if (state.showExportDialog) {
        ExportDialog(
            includeTraces = state.includeTraces,
            exporting = state.exporting,
            onIncludeTraces = onToggleIncludeTraces,
            onDismiss = onDismissExport,
            onConfirm = onConfirmExport,
        )
    }
}

@Composable
private fun DebugTopBar(
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
    exporting: Boolean,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(42.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "诊断",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "全部数据只在这台设备上",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新统计")
                }
                IconButton(onClick = onExport, enabled = !exporting) {
                    if (exporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "分享诊断包")
                    }
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
            )
        }
    }
}

@Composable
private fun EnvironmentCard(environment: DebugEnvironment) {
    MemiCard {
        SectionTitle(text = "运行环境", subtitle = "设备、构建与存储；不含任何账号信息。")
        Spacer(Modifier.height(8.dp))
        InfoRow("版本", "${environment.appVersion} (${environment.versionCode}) · ${environment.buildType}")
        InfoRow("系统", "Android ${environment.androidVersion} · API ${environment.sdkInt}")
        InfoRow("设备", "${environment.manufacturer} ${environment.model}")
        InfoRow("ABI", environment.abi)
        InfoRow("语言/时区", "${environment.locale} · ${environment.timeZone}")
        InfoRow("屏幕", environment.screen)
        InfoRow(
            "存储",
            "可用 ${formatBytes(environment.storageFreeBytes)} / " +
                "共 ${formatBytes(environment.storageTotalBytes)}",
        )
    }
}

@Composable
private fun CrashCard(crash: DiagnosticEntry, onExport: () -> Unit, onClear: () -> Unit) {
    MemiCard(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.BugReport,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "上次异常退出",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = formatTime(crash.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onClear) { Text("清除", style = MaterialTheme.typography.labelSmall) }
        }
        crash.message?.let { message ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        crash.stackTrace?.takeIf { it.isNotBlank() }?.let { stack ->
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    text = stack.take(1200),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 10,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = onExport) {
            Text("分享诊断包", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun HandFeelCard(
    state: DebugUiState,
    onSelectTrace: (LlmTurnTrace) -> Unit,
) {
    val metrics = state.metrics
    MemiCard {
        SectionTitle(
            text = "对话手感",
            subtitle = "最近 ${metrics.calls} 轮主对话；用来判断回复长度、首字延迟和失败率。",
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricPill("首字均值", metrics.avgTtftMs?.let { "${it}ms" } ?: "-", Modifier.weight(1f))
            MetricPill("总耗时 P50", "${metrics.p50LatencyMs}ms", Modifier.weight(1f))
            MetricPill("总耗时 P95", "${metrics.p95LatencyMs}ms", Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricPill("平均字数", "${metrics.avgOutputChars}", Modifier.weight(1f))
            MetricPill("错误", "${metrics.errors}", Modifier.weight(1f))
            MetricPill("调用", "${state.traces.size}", Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "最近模型调用",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "点开看 Prompt 与原始回复",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (state.traces.isEmpty()) {
            Text(
                text = "还没有记录。去聊两句，再回来看看模型实际收到了什么。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            state.traces.take(12).forEachIndexed { index, trace ->
                TraceRow(trace = trace, onClick = { onSelectTrace(trace) })
                if (index < minOf(state.traces.size, 12) - 1) {
                    SoftDivider(Modifier.padding(vertical = 2.dp))
                }
            }
            if (state.traces.size > 12) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "只显示最近 12 次调用；历史最多保留 60 次。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Prompt 与回复原文只在本机；导出诊断包时默认不包含。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

@Composable
private fun TraceRow(trace: LlmTurnTrace, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(
                    if (trace.errorType != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                    CircleShape,
                ),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = labelOf(trace.label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formatTime(trace.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${trace.model.ifBlank { "-" }} · ${trace.rawOutput.length} 字 · " +
                    "${trace.ttftMs?.let { "首字 ${it}ms" } ?: "非流式"} / ${trace.totalMs}ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = trace.errorType ?: "OK",
            style = MaterialTheme.typography.labelSmall,
            color = if (trace.errorType != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun LogsCard(
    state: DebugUiState,
    onLogLevel: (DiagnosticLevel?) -> Unit,
    onLogQuery: (String) -> Unit,
    onClear: () -> Unit,
) {
    val logs = state.filteredLogs
    MemiCard {
        SectionTitle(
            text = "运行日志",
            subtitle = "结构化事件；不记录聊天原文、记忆正文或 API Key。",
            trailing = {
                if (state.logs.isNotEmpty()) {
                    TextButton(onClick = onClear) {
                        Text("清空", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.logQuery,
            onValueChange = onLogQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("搜索事件或参数") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LevelChip("全部", state.logLevel == null) { onLogLevel(null) }
            LevelChip("INFO", state.logLevel == DiagnosticLevel.INFO) {
                onLogLevel(DiagnosticLevel.INFO)
            }
            LevelChip("WARN", state.logLevel == DiagnosticLevel.WARN) {
                onLogLevel(DiagnosticLevel.WARN)
            }
            LevelChip("ERROR", state.logLevel == DiagnosticLevel.ERROR) {
                onLogLevel(DiagnosticLevel.ERROR)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (logs.isEmpty()) {
            Text(
                text = "没有匹配的日志。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            logs.take(80).forEachIndexed { index, entry ->
                LogRow(entry)
                if (index < minOf(logs.size, 80) - 1) {
                    SoftDivider(Modifier.padding(vertical = 2.dp))
                }
            }
            if (logs.size > 80) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "只显示最近 80 条，共 ${logs.size} 条。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LevelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
    )
}

@Composable
private fun LogRow(entry: DiagnosticEntry) {
    var expanded by remember(entry.id) { mutableStateOf(false) }
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(levelColor(entry.level), CircleShape),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = entry.event,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatTime(entry.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
            )
        }
        if (entry.attributes.isNotEmpty() || entry.message != null) {
            Text(
                text = entry.message ?: entry.attributes.entries.joinToString(" · ") { "${it.key}=${it.value}" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) 30 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp, top = 2.dp),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                Text(
                    text = buildString {
                        appendLine(entry.event)
                        entry.attributes.forEach { (key, value) ->
                            appendLine("$key = $value")
                        }
                        entry.message?.let { appendLine("message = $it") }
                        entry.stackTrace?.let {
                            appendLine()
                            appendLine(it)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                )
            }
            TextButton(
                onClick = { copyText(context, entry.event, entry.stackTrace ?: entry.message.orEmpty()) },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("复制", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun DataCard(state: DebugUiState) {
    val counts = state.counts
    MemiCard {
        SectionTitle(text = "本机数据", subtitle = "只读统计，用来判断库和索引是否对得上。")
        Spacer(Modifier.height(8.dp))
        if (counts == null) {
            Text(
                text = "正在统计…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            InfoRow("对话", "${counts.sessions} 段 · ${counts.messages} 条消息")
            InfoRow("记忆", "${counts.memories} 条 · 向量 ${counts.vectors} 条")
            // 「被说过两次以上」「已经淡出」是这套记忆真的在演变的证据，比总条数有用。
            InfoRow("记忆状态", "强化过 ${counts.reinforcedMemories} 条 · 已淡出 ${counts.fadedMemories} 条")
            InfoRow("画像", "偏好 ${counts.intentions} · 目标 ${counts.goals} · 回忆 ${counts.recollections}")
            InfoRow(
                "人格",
                "慢变量 v${counts.growthVersion} · 长大 ${counts.growthPromotions} 次",
            )
            InfoRow("其他", "主动建议 ${counts.proactive} · 审计 ${counts.audits}")
            InfoRow("数据库", formatBytes(counts.databaseBytes))
            VectorLine(state.vectorStatus)
        }
    }
}

@Composable
private fun VectorLine(status: VectorIndexStatus?) {
    if (status == null) {
        InfoRow("向量索引", "读取中…")
        return
    }
    val label = when (status.state) {
        VectorIndexState.READY -> "可用"
        VectorIndexState.INITIALIZING -> "初始化中"
        VectorIndexState.UNAVAILABLE -> "不可用（已回退词面召回）"
    }
    InfoRow("向量索引", "$label · ${status.backend} · ${status.dimension} 维")
    status.detail?.let { InfoRow("索引说明", it) }
}

@Composable
private fun ActionsCard(onExport: () -> Unit, onRebuildVectors: () -> Unit) {
    MemiCard {
        SectionTitle(text = "操作", subtitle = "分享前会先展示包含哪些内容。")
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onExport,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
        ) {
            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("分享诊断包", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onRebuildVectors,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
        ) {
            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("重建向量索引", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "诊断日志有大小上限，会自动轮转；Prompt/回复只保留最近几十轮。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

@Composable
private fun ExportDialog(
    includeTraces: Boolean,
    exporting: Boolean,
    onIncludeTraces: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("分享诊断包") },
        text = {
            Column {
                Text(
                    text = "默认包含设备信息、数据量统计、结构化运行日志与崩溃记录；" +
                        "不包含 API Key、聊天原文或图片本体。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                MemiSwitchRow(
                    title = "包含最近对话与 Prompt",
                    subtitle = "会加入 llm-traces.jsonl：模型收到的完整上下文和原始回复",
                    checked = includeTraces,
                    onCheckedChange = onIncludeTraces,
                )
                if (includeTraces) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "注意：勾选后会带出真实聊天内容，只建议发给你自己的邮箱。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !exporting) {
                if (exporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text("生成并分享")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TraceDetailDialog(
    trace: LlmTurnTrace,
    messages: List<ChatMessage>,
    relatedLogs: List<DiagnosticEntry>,
    replayTemperature: Float,
    replay: ReplayState,
    onClose: () -> Unit,
    onReplayTemperature: (Float) -> Unit,
    onReplay: () -> Unit,
) {
    val context = LocalContext.current
    val sliderState = remember {
        SliderState(value = replayTemperature, steps = 0, trackRange = 0f..1.2f)
    }
    LaunchedEffect(replayTemperature) {
        if (sliderState.value != replayTemperature) sliderState.value = replayTemperature
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${labelOf(trace.label)} · 调用详情",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "${trace.model.ifBlank { "-" }} · temp ${trace.temperature} · " +
                                "${trace.totalMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            copyText(
                                context,
                                "prompt",
                                buildString {
                                    appendLine(trace.system)
                                    trace.messages.forEach { appendLine("${it.role}: ${it.content}") }
                                },
                            )
                        },
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制 Prompt")
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = MemiDimens.ScreenGutter,
                        end = MemiDimens.ScreenGutter,
                        top = 12.dp,
                        bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { TraceHeader(trace) }

                    if (relatedLogs.isNotEmpty()) {
                        item {
                            SectionCard("本轮事件") {
                                relatedLogs.forEachIndexed { index, entry ->
                                    Text(
                                        text = "${formatTime(entry.timestamp)} · ${entry.event}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = levelColor(entry.level),
                                    )
                                    val detail = entry.message
                                        ?: entry.attributes.entries.joinToString(" · ") {
                                            "${it.key}=${it.value}"
                                        }
                                    if (detail.isNotBlank()) {
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (index < relatedLogs.lastIndex) {
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        }
                    }

                    if (messages.isNotEmpty()) {
                        item {
                            SectionCard("本轮落库") {
                                messages.forEachIndexed { index, message ->
                                    Text(
                                        text = "${roleLabel(message.role.name)}：${MessageProjection.transcript(message)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (index < messages.lastIndex) Spacer(Modifier.height(6.dp))
                                }
                            }
                        }
                    }

                    item {
                        SectionCard("System Prompt") {
                            SelectionContainer {
                                Text(
                                    text = trace.system,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    item {
                        SectionCard("Messages") {
                            if (trace.messages.isEmpty()) {
                                Text(
                                    text = "没有消息。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                trace.messages.forEachIndexed { index, message ->
                                    TraceMessageRow(message)
                                    if (index < trace.messages.lastIndex) {
                                        SoftDivider(Modifier.padding(vertical = 6.dp))
                                    }
                                }
                            }
                        }
                    }

                    item {
                        SectionCard("模型原始输出") {
                            SelectionContainer {
                                Text(
                                    text = trace.rawOutput.ifBlank { "（空）" },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }

                    trace.errorMessage?.let { error ->
                        item {
                            SectionCard("错误", isError = true) {
                                Text(
                                    text = "${trace.errorType ?: "Error"}: $error",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }

                    item {
                        SectionCard("重放") {
                            Text(
                                text = "用当前设置重新跑一遍这个 Prompt，不写入聊天记录。" +
                                    "图片在 trace 里只存了数量，重放时不会带图。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "temperature ${String.format("%.2f", replayTemperature)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(130.dp),
                                )
                                Slider(
                                    state = sliderState,
                                    onValueChange = onReplayTemperature,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = onReplay,
                                enabled = !replay.running,
                                shape = RoundedCornerShape(MemiDimens.ControlRadius),
                            ) {
                                if (replay.running) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text("重放", style = MaterialTheme.typography.labelMedium)
                            }
                            replay.output?.let { output ->
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "重放结果（${replay.durationMs ?: 0}ms）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                Spacer(Modifier.height(4.dp))
                                SelectionContainer {
                                    Text(
                                        text = output,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            replay.error?.let { error ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TraceHeader(trace: LlmTurnTrace) {
    MemiCard {
        InfoRow("时间", formatTime(trace.createdAt))
        InfoRow("模型", "${trace.model.ifBlank { "-" }} @ ${trace.baseUrlHost.ifBlank { "-" }}")
        InfoRow("参数", "temperature ${trace.temperature} · label ${trace.label}")
        InfoRow("Prompt", "${trace.promptChars} 字 · ${trace.messages.size} 条消息")
        InfoRow(
            "耗时",
            "首字 ${trace.ttftMs?.let { "${it}ms" } ?: "-"} · 总计 ${trace.totalMs}ms",
        )
        if (trace.promptTokens != null || trace.completionTokens != null) {
            InfoRow("Token", "${trace.promptTokens ?: "-"} / ${trace.completionTokens ?: "-"}")
        }
        if (trace.traceId != null) {
            trace.traceId?.let { InfoRow("轮次", it) }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    isError: Boolean = false,
    content: @Composable () -> Unit,
) {
    MemiCard(
        containerColor = if (isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
        } else {
            MaterialTheme.colorScheme.surface
        },
    ) {
        SectionTitle(text = title)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun TraceMessageRow(message: LlmTraceMessage) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = roleLabel(message.role),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${message.content.length} 字" +
                    if (message.imageCount > 0) " · 图片 ${message.imageCount} 张" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        SelectionContainer {
            Text(
                text = message.content.ifBlank { "（空）" },
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(86.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MetricPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun InlineLine(message: String, isError: Boolean, onDismiss: () -> Unit) {
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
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
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("知道了", style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

@Composable
private fun levelColor(level: DiagnosticLevel): Color = when (level) {
    DiagnosticLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    DiagnosticLevel.INFO -> MaterialTheme.colorScheme.secondary
    DiagnosticLevel.WARN -> MaterialTheme.colorScheme.tertiary
    DiagnosticLevel.ERROR -> MaterialTheme.colorScheme.error
}

private fun labelOf(label: String): String = when (label) {
    "chat" -> "对话"
    "repair" -> "重写"
    "route" -> "路由"
    "summary" -> "摘要"
    "connection" -> "连通性"
    "replay" -> "重放"
    else -> label
}

private fun roleLabel(role: String): String = when (role.lowercase()) {
    "assistant", "model" -> "助手"
    "system" -> "System"
    else -> "你"
}

private fun copyText(context: Context, label: String, text: String) {
    if (text.isBlank()) return
    try {
        val manager = context.getSystemService(ClipboardManager::class.java)
        manager?.setPrimaryClip(ClipData.newPlainText("Memi $label", text))
    } catch (_: Exception) {
        // 剪贴板不可用时不影响查看。
    }
}
