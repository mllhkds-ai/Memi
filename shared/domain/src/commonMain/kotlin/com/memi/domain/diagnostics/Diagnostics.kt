package com.memi.domain.diagnostics

import com.memi.domain.model.Ids
import kotlin.time.Clock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class DiagnosticLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

/**
 * 一条结构化诊断事件。
 *
 * 刻意只放"技术元数据"：模型、状态码、耗时、数量、异常类型。用户原文、
 * 记忆正文、Prompt、图片和 Key 都不应该出现在这里——诊断包是要发出去的。
 * 需要看 Prompt/回复时走 [LlmTurnTrace]，那是另一份只在本机保存的数据。
 */
@Serializable
data class DiagnosticEntry(
    val id: String,
    val timestamp: Long,
    val level: DiagnosticLevel,
    val event: String,
    val attributes: Map<String, String> = emptyMap(),
    val message: String? = null,
    val stackTrace: String? = null,
)

interface DiagnosticsStore {
    val entries: StateFlow<List<DiagnosticEntry>>
    val crash: StateFlow<DiagnosticEntry?>

    fun append(entry: DiagnosticEntry)

    fun recordCrash(entry: DiagnosticEntry)

    /** 从磁盘补历史；重复调用应幂等。 */
    suspend fun loadPersisted()

    suspend fun clear()

    suspend fun consumeCrash()

    /** 已落盘日志的 JSONL 文本，供诊断包导出。 */
    suspend fun exportJsonl(): String
}

/**
 * 全进程诊断入口。
 *
 * 用单例而不是给每个类加构造函数参数：日志会出现在 network / agent / data / UI
 * 四层，逐层注入只会让签名越来越长。测试里用 [resetForTest] 换回 No-op。
 */
object Diagnostics {

    private const val MAX_ATTRIBUTES = 24
    private const val MAX_ATTRIBUTE_CHARS = 200
    private const val MAX_MESSAGE_CHARS = 500
    private const val MAX_STACK_CHARS = 16_000

    /** 键名精确匹配才脱敏：`promptChars` 这类长度指标必须保留。 */
    private val SENSITIVE_KEYS = setOf(
        "apikey",
        "api_key",
        "authorization",
        "password",
        "secret",
        "content",
        "prompt",
        "text",
        "message",
        "memory",
        "image",
        "response",
        "body",
        "usertext",
        "reply",
    )

    @Volatile
    private var store: DiagnosticsStore? = null

    fun install(store: DiagnosticsStore) {
        this.store = store
    }

    fun resetForTest() {
        store = null
    }

    fun debug(event: String, attributes: Map<String, String> = emptyMap()) {
        log(DiagnosticLevel.DEBUG, event, attributes)
    }

    fun info(event: String, attributes: Map<String, String> = emptyMap()) {
        log(DiagnosticLevel.INFO, event, attributes)
    }

    fun warn(event: String, attributes: Map<String, String> = emptyMap(), message: String? = null) {
        log(DiagnosticLevel.WARN, event, attributes, message)
    }

    fun error(
        event: String,
        error: Throwable? = null,
        attributes: Map<String, String> = emptyMap(),
        message: String? = null,
    ) {
        log(DiagnosticLevel.ERROR, event, attributes, message ?: error?.message, error)
    }

    fun crash(error: Throwable, attributes: Map<String, String> = emptyMap()) {
        val entry = entry(
            level = DiagnosticLevel.ERROR,
            event = "app.crash",
            attributes = attributes + ("errorType" to error::class.simpleName.orEmpty()),
            message = error.message,
            error = error,
        )
        store?.recordCrash(entry)
    }

    private fun log(
        level: DiagnosticLevel,
        event: String,
        attributes: Map<String, String>,
        message: String? = null,
        error: Throwable? = null,
    ) {
        val current = store ?: return
        current.append(
            entry(
                level = level,
                event = event,
                attributes = attributes,
                message = message,
                error = error,
            ),
        )
    }

    private fun entry(
        level: DiagnosticLevel,
        event: String,
        attributes: Map<String, String>,
        message: String?,
        error: Throwable?,
    ): DiagnosticEntry = DiagnosticEntry(
        id = Ids.newId("diag"),
        timestamp = Clock.System.now().toEpochMilliseconds(),
        level = level,
        event = event.take(80),
        attributes = sanitize(attributes),
        message = message?.take(MAX_MESSAGE_CHARS),
        stackTrace = error?.stackTraceToString()?.take(MAX_STACK_CHARS),
    )

    private fun sanitize(attributes: Map<String, String>): Map<String, String> =
        attributes.entries
            .take(MAX_ATTRIBUTES)
            .associate { (key, value) ->
                val sensitive = key.lowercase() in SENSITIVE_KEYS
                key.take(48) to if (sensitive) "***" else value.take(MAX_ATTRIBUTE_CHARS)
            }
}
