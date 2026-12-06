package com.memi.feature.debug

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.data.MemoryVectorInitializer
import com.memi.domain.diagnostics.DebugEnvironment
import com.memi.domain.diagnostics.DiagnosticEntry
import com.memi.domain.diagnostics.DiagnosticLevel
import com.memi.domain.diagnostics.DiagnosticsStore
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.diagnostics.LlmTurnTrace
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.ModelCatalog
import com.memi.domain.model.MemoryStatus
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.repository.VectorIndexStatus
import com.memi.domain.model.LanguageModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DebugCounts(
    val sessions: Int = 0,
    val messages: Int = 0,
    val memories: Int = 0,
    /** 被重复提到过（证据 ≥ 2）的记忆条数。 */
    val reinforcedMemories: Int = 0,
    /** 已经淡出、不再参与召回的条数。 */
    val fadedMemories: Int = 0,
    val intentions: Int = 0,
    val goals: Int = 0,
    val recollections: Int = 0,
    val proactive: Int = 0,
    val audits: Int = 0,
    val vectors: Int = 0,
    val growthVersion: Int = 1,
    val growthPromotions: Int = 0,
    val databaseBytes: Long = 0L,
)

data class DebugConfig(
    val baseUrlHost: String = "",
    val model: String = "",
    val temperature: Float = 0f,
    val thinking: Boolean = false,
    val autoPlayTts: Boolean = false,
    val hasApiKey: Boolean = false,
)

data class TraceMetrics(
    val calls: Int = 0,
    val errors: Int = 0,
    val p50LatencyMs: Long = 0,
    val p95LatencyMs: Long = 0,
    val avgTtftMs: Long? = null,
    val avgOutputChars: Int = 0,
) {
    companion object {
        fun from(traces: List<LlmTurnTrace>): TraceMetrics {
            val chats = traces.filter { it.label == "chat" && !it.cancelled }
            val latencies = chats.map { it.totalMs }.sorted()
            val ttft = chats.mapNotNull { it.ttftMs }
            return TraceMetrics(
                calls = chats.size,
                errors = chats.count { it.errorType != null },
                p50LatencyMs = percentile(latencies, 0.5),
                p95LatencyMs = percentile(latencies, 0.95),
                avgTtftMs = ttft.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                avgOutputChars = chats.takeIf { it.isNotEmpty() }
                    ?.map { it.rawOutput.length }
                    ?.average()
                    ?.toInt()
                    ?: 0,
            )
        }

        private fun percentile(sorted: List<Long>, p: Double): Long {
            if (sorted.isEmpty()) return 0L
            val index = ((sorted.size - 1) * p).toInt().coerceIn(sorted.indices)
            return sorted[index]
        }
    }
}

data class ReplayState(
    val running: Boolean = false,
    val output: String? = null,
    val error: String? = null,
    val durationMs: Long? = null,
)

data class DebugUiState(
    val environment: DebugEnvironment,
    val config: DebugConfig? = null,
    val counts: DebugCounts? = null,
    val vectorStatus: VectorIndexStatus? = null,
    val traces: List<LlmTurnTrace> = emptyList(),
    val logs: List<DiagnosticEntry> = emptyList(),
    val crash: DiagnosticEntry? = null,
    val selectedTrace: LlmTurnTrace? = null,
    val selectedMessages: List<ChatMessage> = emptyList(),
    val replayTemperature: Float = 0.8f,
    val replay: ReplayState = ReplayState(),
    val logLevel: DiagnosticLevel? = null,
    val logQuery: String = "",
    val showExportDialog: Boolean = false,
    val includeTraces: Boolean = false,
    val exporting: Boolean = false,
    val exportedFile: String? = null,
    val notice: String? = null,
    val error: String? = null,
) {
    val metrics: TraceMetrics
        get() = TraceMetrics.from(traces)

    val filteredLogs: List<DiagnosticEntry>
        get() {
            val query = logQuery.trim()
            return logs
                .sortedByDescending { it.timestamp }
                .filter { entry ->
                    (logLevel == null || entry.level == logLevel) &&
                        (query.isEmpty() ||
                            entry.event.contains(query, ignoreCase = true) ||
                            entry.message?.contains(query, ignoreCase = true) == true ||
                            entry.attributes.any { (key, value) ->
                                key.contains(query, ignoreCase = true) ||
                                    value.contains(query, ignoreCase = true)
                            })
                }
        }
}

/**
 * 诊断页的状态机。
 *
 * 所有内容都来自本机；模型 Prompt 与回复原文只在 [LlmTraceStore] 里，
 * 导出时必须由用户显式勾选，默认只导技术元数据。
 */
class DebugViewModel(
    private val context: Context,
    private val environment: DebugEnvironment,
    private val diagnostics: DiagnosticsStore,
    private val traces: LlmTraceStore,
    private val settingsRepository: SettingsRepository,
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val intentionRepository: IntentionRepository,
    private val goalRepository: GoalRepository,
    private val recollectionRepository: RecollectionRepository,
    private val proactiveRepository: ProactiveRepository,
    private val auditRepository: AgentAuditRepository,
    private val personaRepository: PersonaRepository,
    private val vectorIndex: MemoryVectorIndex,
    private val vectorInitializer: MemoryVectorInitializer,
    private val languageModel: LanguageModel,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DebugUiState(environment = environment))
    val uiState: StateFlow<DebugUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                diagnostics.loadPersisted()
                traces.loadPersisted()
            } catch (_: Exception) {
                // 历史日志读不出来时仍可看本次进程的实时数据。
            }
            refreshCounts()
        }
        viewModelScope.launch {
            diagnostics.entries.collect { entries ->
                _uiState.update { it.copy(logs = entries) }
            }
        }
        viewModelScope.launch {
            diagnostics.crash.collect { crash ->
                _uiState.update { it.copy(crash = crash) }
            }
        }
        viewModelScope.launch {
            traces.traces.collect { list ->
                _uiState.update { it.copy(traces = list) }
            }
        }
        viewModelScope.launch {
            vectorIndex.status.collect { status ->
                _uiState.update { it.copy(vectorStatus = status) }
            }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update {
                    it.copy(
                        config = DebugConfig(
                            baseUrlHost = ModelCatalog.hostOf(settings.baseUrl)
                                ?: settings.baseUrl,
                            model = settings.model,
                            temperature = settings.temperature,
                            thinking = settings.enableThinking,
                            autoPlayTts = settings.autoPlayTts,
                            hasApiKey = settings.hasApiKey,
                        ),
                    )
                }
            }
        }
    }

    fun refreshCounts() {
        viewModelScope.launch {
            val counts = loadCounts()
            _uiState.update { it.copy(counts = counts) }
        }
    }

    private suspend fun loadCounts(): DebugCounts = withContext(Dispatchers.IO) {
        val memories = runCatching { memoryRepository.all() }.getOrDefault(emptyList())
        val growth = runCatching { personaRepository.growth() }.getOrNull()
        DebugCounts(
            sessions = runCatching { conversationRepository.allSessions().size }.getOrDefault(0),
            messages = runCatching {
                conversationRepository.observeAllMessages().first().size
            }.getOrDefault(0),
            memories = memories.size,
            reinforcedMemories = memories.count { it.evidenceCount >= 2 },
            fadedMemories = memories.count { it.status == MemoryStatus.FADED },
            intentions = runCatching { intentionRepository.all().size }.getOrDefault(0),
            goals = runCatching { goalRepository.all().size }.getOrDefault(0),
            recollections = runCatching { recollectionRepository.all().size }.getOrDefault(0),
            proactive = runCatching { proactiveRepository.all().size }.getOrDefault(0),
            audits = runCatching { auditRepository.observeRecent(100).first().size }
                .getOrDefault(0),
            vectors = runCatching { vectorIndex.count() }.getOrDefault(0),
            growthVersion = growth?.version ?: 1,
            growthPromotions = growth?.promotions ?: 0,
            databaseBytes = runCatching {
                context.getDatabasePath("memi.db").length()
            }.getOrDefault(0L),
        )
    }

    fun selectTrace(trace: LlmTurnTrace) {
        _uiState.update {
            it.copy(
                selectedTrace = trace,
                selectedMessages = emptyList(),
                replay = ReplayState(),
            )
        }
        val sessionId = trace.sessionId ?: return
        val traceId = trace.traceId ?: return
        viewModelScope.launch {
            val messages = runCatching {
                conversationRepository.messagesFor(sessionId, CARD_SCAN_LIMIT)
            }.getOrDefault(emptyList())
                .filter { it.turnId == traceId }
                .sortedBy { it.createdAt }
            _uiState.update { state ->
                if (state.selectedTrace?.id == trace.id) {
                    state.copy(selectedMessages = messages)
                } else {
                    state
                }
            }
        }
    }

    fun closeTrace() {
        _uiState.update {
            it.copy(selectedTrace = null, selectedMessages = emptyList(), replay = ReplayState())
        }
    }

    fun setReplayTemperature(value: Float) {
        _uiState.update { it.copy(replayTemperature = value.coerceIn(0f, 1.2f)) }
    }

    fun replaySelected() {
        val state = _uiState.value
        val trace = state.selectedTrace ?: return
        if (state.replay.running) return
        if (!languageModel.isConfigured) {
            _uiState.update { it.copy(error = "还没有接入模型，先去设置里填 API Key") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(replay = ReplayState(running = true), error = null) }
            val startedAt = System.currentTimeMillis()
            val prompt = LlmPrompt(
                system = trace.system,
                messages = trace.messages.map { LlmMessage(role = it.role, content = it.content) },
                traceId = trace.traceId,
                sessionId = trace.sessionId,
                label = "replay",
            )
            val result = try {
                Result.success(languageModel.complete(prompt, state.replayTemperature))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            val duration = System.currentTimeMillis() - startedAt
            _uiState.update {
                it.copy(
                    replay = result.fold(
                        onSuccess = { output ->
                            ReplayState(output = output, durationMs = duration)
                        },
                        onFailure = { error ->
                            ReplayState(error = error.message ?: "重放失败", durationMs = duration)
                        },
                    ),
                )
            }
        }
    }

    fun setLogLevel(level: DiagnosticLevel?) {
        _uiState.update { it.copy(logLevel = level) }
    }

    fun setLogQuery(query: String) {
        _uiState.update { it.copy(logQuery = query) }
    }

    fun requestExport() {
        _uiState.update { it.copy(showExportDialog = true) }
    }

    fun dismissExport() {
        _uiState.update { it.copy(showExportDialog = false) }
    }

    fun setIncludeTraces(include: Boolean) {
        _uiState.update { it.copy(includeTraces = include) }
    }

    fun confirmExport() {
        val state = _uiState.value
        if (state.exporting) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(showExportDialog = false, exporting = true, error = null, notice = null)
            }
            val result = try {
                Result.success(withContext(Dispatchers.IO) { writeBundle(state.includeTraces) })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            result.fold(
                onSuccess = { file ->
                    _uiState.update {
                        it.copy(
                            exporting = false,
                            exportedFile = file.absolutePath,
                            includeTraces = false,
                            notice = "诊断包已生成",
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            exporting = false,
                            error = "生成诊断包失败：${error.message ?: "未知错误"}",
                        )
                    }
                },
            )
        }
    }

    fun consumeExportedFile() {
        _uiState.update { it.copy(exportedFile = null) }
    }

    fun clearLogs() {
        viewModelScope.launch {
            diagnostics.clear()
            _uiState.update { it.copy(logs = emptyList(), notice = "诊断日志已清空") }
        }
    }

    fun clearCrash() {
        viewModelScope.launch {
            diagnostics.consumeCrash()
            _uiState.update { it.copy(crash = null, notice = "崩溃记录已清除") }
        }
    }

    fun rebuildVectors() {
        viewModelScope.launch {
            _uiState.update { it.copy(notice = "正在重建向量索引…", error = null) }
            val result = runCatching { vectorInitializer.ensureIndexed() }
            result.fold(
                onSuccess = { count ->
                    refreshCounts()
                    _uiState.update { it.copy(notice = "向量索引检查完成，补建 $count 条") }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(error = "重建失败：${error.message ?: "未知错误"}") }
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

    private suspend fun writeBundle(includeTraces: Boolean): File {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(dir, "memi-diagnostics-$stamp.zip")
        val state = _uiState.value
        val info = buildJsonObject {
            put("appVersion", environment.appVersion)
            put("versionCode", environment.versionCode)
            put("buildType", environment.buildType)
            put("packageName", environment.packageName)
            put("androidVersion", environment.androidVersion)
            put("sdkInt", environment.sdkInt)
            put("manufacturer", environment.manufacturer)
            put("model", environment.model)
            put("abi", environment.abi)
            put("locale", environment.locale)
            put("timeZone", environment.timeZone)
            put("screen", environment.screen)
            put("storageFreeBytes", environment.storageFreeBytes)
            put("storageTotalBytes", environment.storageTotalBytes)
            put("baseUrlHost", state.config?.baseUrlHost.orEmpty())
            put("modelName", state.config?.model.orEmpty())
            put("temperature", state.config?.temperature ?: 0f)
            put("thinking", state.config?.thinking ?: false)
            put("autoPlayTts", state.config?.autoPlayTts ?: false)
            put("hasApiKey", state.config?.hasApiKey ?: false)
            put("sessions", state.counts?.sessions ?: 0)
            put("messages", state.counts?.messages ?: 0)
            put("memories", state.counts?.memories ?: 0)
            put("intentions", state.counts?.intentions ?: 0)
            put("goals", state.counts?.goals ?: 0)
            put("recollections", state.counts?.recollections ?: 0)
            put("proactive", state.counts?.proactive ?: 0)
            put("audits", state.counts?.audits ?: 0)
            put("vectors", state.counts?.vectors ?: 0)
            put("databaseBytes", state.counts?.databaseBytes ?: 0L)
            put("vectorState", state.vectorStatus?.state?.name.orEmpty())
            put("vectorDim", state.vectorStatus?.dimension ?: 0)
        }
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putText("environment.json", info.toString())
            zip.putText("diagnostics.jsonl", diagnostics.exportJsonl())
            state.crash?.let { crash ->
                zip.putText("crash.json", crashJson(crash))
            }
            if (includeTraces) {
                zip.putText("llm-traces.jsonl", traces.exportJsonl())
            }
            zip.putText("README.txt", readme(includeTraces))
        }
        return target
    }

    private fun crashJson(crash: DiagnosticEntry): String = buildJsonObject {
        put("id", crash.id)
        put("timestamp", crash.timestamp)
        put("level", crash.level.name)
        put("event", crash.event)
        put("message", crash.message.orEmpty())
        put("stackTrace", crash.stackTrace.orEmpty())
    }.toString()

    private fun readme(includeTraces: Boolean): String = buildString {
        appendLine("Memi 诊断包")
        appendLine("生成时间：${formatTime(System.currentTimeMillis())}")
        appendLine("版本：${environment.appVersion} (${environment.versionCode})")
        appendLine()
        appendLine("包含：")
        appendLine("- environment.json：设备、构建、模型配置（不含 Key）与数据量统计")
        appendLine("- diagnostics.jsonl：结构化运行日志（不含聊天/记忆正文）")
        appendLine("- crash.json：最近一次未捕获异常（如有）")
        if (includeTraces) {
            appendLine("- llm-traces.jsonl：最近的大模型 Prompt 与原始回复（含对话原文，敏感）")
        }
        appendLine()
        appendLine("不包含：API Key、Authorization、图片文件本体。")
        appendLine("注意：错误信息可能包含模型服务返回的片段，但不含主动收集的聊天正文。")
    }

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private companion object {
        const val CARD_SCAN_LIMIT = 500
    }
}

internal fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
