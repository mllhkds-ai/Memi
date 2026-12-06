package com.memi.debugbridge

import com.memi.domain.model.LlmPrompt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal data class MockResponse(
    val chunks: List<String>,
    val ttftMs: Long = 0L,
    val chunkDelayMs: Long = 0L,
    val error: String? = null,
    val statusCode: Int? = null,
    val errorAfterChunks: Int = Int.MAX_VALUE,
)

private data class MockRequest(
    val label: String,
    val promptChars: Int,
    val systemChars: Int,
    val messageCount: Int,
    val temperature: Float,
    val matched: Boolean,
    val at: Long,
)

/**
 * 脚本化模型的队列/捕获状态。
 *
 * 队列按 Prompt label 消费；chat / consolidate / recollection / repair 没有默认值，
 * 没写脚本就明确失败（并计入 misses），避免「模型没输出」被业务层的本地兜底悄悄吞掉。
 */
internal class MockModelController {

    @Volatile
    var enabled: Boolean = false
        private set

    /** 安装器成功覆盖 Koin 后置 true；否则 model.mock 只是空转。 */
    @Volatile
    var installed: Boolean = false

    @Volatile
    var strict: Boolean = false
        private set

    private val lock = Any()
    private val queues = mutableMapOf<String, ArrayDeque<MockResponse>>()
    private val requests = mutableListOf<MockRequest>()
    private var misses = 0

    fun load(config: JsonObject) {
        synchronized(lock) {
            (config["enabled"] as? JsonPrimitive)?.booleanOrNull?.let { enabled = it }
            (config["strict"] as? JsonPrimitive)?.booleanOrNull?.let { strict = it }
            val queueObject = config["queues"] as? JsonObject ?: return
            queues.clear()
            requests.clear()
            misses = 0
            queueObject.forEach { (label, element) ->
                val array = element as? JsonArray ?: return@forEach
                val queue = ArrayDeque<MockResponse>()
                array.forEach { item ->
                    (item as? JsonObject)?.let { queue.addLast(parseResponse(it)) }
                }
                queues[label] = queue
            }
        }
    }

    fun next(prompt: LlmPrompt, temperature: Float): MockResponse? {
        synchronized(lock) {
            val queue = queues[prompt.label]
            val fallback = defaultResponse(prompt.label)
            val response = when {
                queue != null && queue.isNotEmpty() -> queue.removeFirst()
                strict -> null
                else -> fallback
            }
            val matched = response != null
            if (!matched) misses++
            requests += MockRequest(
                label = prompt.label,
                promptChars = prompt.system.length + prompt.messages.sumOf { it.content.length },
                systemChars = prompt.system.length,
                messageCount = prompt.messages.size,
                temperature = temperature,
                matched = matched,
                at = System.currentTimeMillis(),
            )
            if (requests.size > MAX_REQUESTS) requests.removeAt(0)
            return response
        }
    }

    fun stateJson(): JsonObject = synchronized(lock) {
        buildJsonObject {
            put("enabled", enabled)
            put("installed", installed)
            put("strict", strict)
            put("misses", misses)
            putJsonObject("queues") {
                queues.forEach { (label, queue) -> put(label, queue.size) }
            }
        }
    }

    fun requestsJson(limit: Int): JsonObject = synchronized(lock) {
        buildJsonObject {
            put("enabled", enabled)
            put("strict", strict)
            put("misses", misses)
            putJsonArray("requests") {
                requests.takeLast(limit.coerceIn(1, 200)).forEach { request ->
                    add(
                        buildJsonObject {
                            put("label", request.label)
                            put("promptChars", request.promptChars)
                            put("systemChars", request.systemChars)
                            put("messageCount", request.messageCount)
                            put("temperature", request.temperature)
                            put("matched", request.matched)
                            put("at", request.at)
                        },
                    )
                }
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            enabled = false
            strict = false
            queues.clear()
            requests.clear()
            misses = 0
        }
    }

    private fun defaultResponse(label: String): MockResponse? = when (label) {
        // 低置信度路由：SemanticRouter 会忽略，回落到规则感知。
        "route" -> MockResponse(
            chunks = listOf("""{"intent":"SMALL_TALK","confidence":0.0,"skills":[],"tool":null}"""),
        )
        "goal-extract", "intention-extract" -> MockResponse(chunks = listOf("""{"items":[]}"""))
        else -> null
    }

    private fun parseResponse(item: JsonObject): MockResponse {
        val chunks = (item["chunks"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val text = (item["text"] as? JsonPrimitive)?.contentOrNull
        val resolvedChunks = when {
            chunks.isNotEmpty() -> chunks
            !text.isNullOrEmpty() -> listOf(text)
            else -> listOf("")
        }
        return MockResponse(
            chunks = resolvedChunks,
            ttftMs = (item["ttftMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
            chunkDelayMs = (item["chunkDelayMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
            error = (item["error"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
            statusCode = (item["statusCode"] as? JsonPrimitive)?.intOrNull,
            errorAfterChunks = (item["afterChunks"] as? JsonPrimitive)?.intOrNull
                ?: Int.MAX_VALUE,
        )
    }

    private companion object {
        const val MAX_REQUESTS = 100
    }
}
