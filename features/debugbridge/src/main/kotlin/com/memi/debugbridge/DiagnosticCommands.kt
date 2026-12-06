package com.memi.debugbridge

import com.memi.domain.diagnostics.DiagnosticEntry
import com.memi.domain.diagnostics.DiagnosticLevel
import com.memi.domain.diagnostics.DiagnosticsStore
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.diagnostics.LlmTurnTrace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun diagnosticCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "diagnostics.logs",
        summary = "按 level/event/query/since 查诊断日志",
        args = listOf(
            DebugArgSpec("level", "string", description = "DEBUG/INFO/WARN/ERROR"),
            DebugArgSpec("event", "string", description = "事件名子串"),
            DebugArgSpec("query", "string", description = "event/message/attributes 子串"),
            DebugArgSpec("since", "long", description = "毫秒时间戳"),
            DebugArgSpec("limit", "int", description = "默认 100"),
        ),
    ) { context, args -> logs(context, args) },

    DebugCommandSpec(
        name = "traces.list",
        summary = "最近的 LLM 调用现场",
        args = listOf(
            DebugArgSpec("label", "string", description = "chat/route/consolidate/repair..."),
            DebugArgSpec("limit", "int", description = "默认 20"),
            DebugArgSpec("includeContent", "bool", description = "默认 false，只给元数据"),
        ),
    ) { context, args -> traces(context, args) },

    DebugCommandSpec(
        name = "traces.get",
        summary = "按 id 取完整 Prompt/输出",
        args = listOf(DebugArgSpec("id", "string", required = true)),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val trace = context.koin.get<LlmTraceStore>().traces.value.firstOrNull { it.id == id }
            ?: throw DebugCommandException("NOT_FOUND", "trace 不存在：$id", httpStatus = 404)
        buildJsonObject {
            put("trace", encode(LlmTurnTrace.serializer(), trace))
        }
    },
)

private fun logs(context: DebugContext, args: JsonObject): JsonObject {
    val store = context.koin.get<DiagnosticsStore>()
    val level = args.stringArg("level")?.uppercase()?.let { name ->
        runCatching { DiagnosticLevel.valueOf(name) }.getOrNull()
    }
    val event = args.stringArg("event")
    val query = args.stringArg("query")?.lowercase()
    val since = args.longArg("since") ?: 0L
    val limit = (args.intArg("limit") ?: 100).coerceIn(1, 1000)
    val entries = store.entries.value
        .asReversed()
        .asSequence()
        .filter { it.timestamp >= since }
        .filter { level == null || it.level == level }
        .filter { event == null || it.event.contains(event, ignoreCase = true) }
        .filter { entry ->
            query == null ||
                entry.event.lowercase().contains(query) ||
                entry.message?.lowercase()?.contains(query) == true ||
                entry.attributes.any { (key, value) ->
                    key.lowercase().contains(query) || value.lowercase().contains(query)
                }
        }
        .take(limit)
        .toList()
    return buildJsonObject {
        put("total", store.entries.value.size)
        put("entries", listJson(DiagnosticEntry.serializer(), entries))
    }
}

private fun traces(context: DebugContext, args: JsonObject): JsonObject {
    val store = context.koin.get<LlmTraceStore>()
    val label = args.stringArg("label")
    val limit = (args.intArg("limit") ?: 20).coerceIn(1, 200)
    val includeContent = args.boolArg("includeContent") ?: false
    val all = store.traces.value
    val filtered = all.filter { label == null || it.label == label }.take(limit)
    return buildJsonObject {
        put("total", all.size)
        putJsonArray("traces") {
            filtered.forEach { trace ->
                add(
                    if (includeContent) {
                        encode(LlmTurnTrace.serializer(), trace)
                    } else {
                        summary(trace)
                    },
                )
            }
        }
    }
}

private fun summary(trace: LlmTurnTrace): JsonObject = buildJsonObject {
    put("id", trace.id)
    put("createdAt", trace.createdAt)
    trace.traceId?.let { put("traceId", it) }
    trace.sessionId?.let { put("sessionId", it) }
    put("label", trace.label)
    put("model", trace.model)
    put("promptChars", trace.promptChars)
    put("rawOutputChars", trace.rawOutput.length)
    trace.ttftMs?.let { put("ttftMs", it) }
    put("totalMs", trace.totalMs)
    trace.statusCode?.let { put("statusCode", it) }
    trace.errorType?.let { put("errorType", it) }
    put("cancelled", trace.cancelled)
}

private fun <T> encode(
    serializer: kotlinx.serialization.KSerializer<T>,
    value: T,
): kotlinx.serialization.json.JsonElement =
    debugJson.encodeToJsonElement(serializer, value)

private fun <T> listJson(
    serializer: kotlinx.serialization.KSerializer<T>,
    values: List<T>,
): kotlinx.serialization.json.JsonArray = buildJsonArray {
    values.forEach { add(debugJson.encodeToJsonElement(serializer, it)) }
}
