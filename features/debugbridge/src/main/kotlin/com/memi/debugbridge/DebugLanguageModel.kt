package com.memi.debugbridge

import com.memi.domain.diagnostics.LlmTraceMessage
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.diagnostics.LlmTurnTrace
import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmException
import com.memi.domain.model.LlmPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * 包在真实模型外面的一层：Mock 关闭时完全透传；打开时按脚本回放。
 *
 * 每次 Mock 调用都写一条 `model="mock"` 的 LlmTurnTrace，因此 `traces` 命令与诊断页
 * 仍然能看到模型实际收到的 Prompt，不需要另建一套记录。
 */
internal class DebugLanguageModel(
    private val real: LanguageModel,
    private val controller: MockModelController,
    private val traces: LlmTraceStore,
) : LanguageModel {

    override val isConfigured: Boolean
        get() = controller.enabled || real.isConfigured

    override fun stream(prompt: LlmPrompt, temperature: Float): Flow<String> = flow {
        if (!controller.enabled) {
            real.stream(prompt, temperature).collect { emit(it) }
            return@flow
        }
        val started = System.currentTimeMillis()
        var firstAt: Long? = null
        val output = StringBuilder()
        var failure: LlmException? = null
        var cancelled = false
        try {
            val response = controller.next(prompt, temperature)
                ?: throw LlmException("NO_MOCK_SCRIPT: label=${prompt.label}")
            if (response.ttftMs > 0L) delay(response.ttftMs)
            response.chunks.forEachIndexed { index, chunk ->
                if (response.chunkDelayMs > 0L && index > 0) delay(response.chunkDelayMs)
                if (chunk.isNotEmpty()) {
                    if (firstAt == null) firstAt = System.currentTimeMillis()
                    output.append(chunk)
                    emit(chunk)
                }
                if (response.error != null && index + 1 >= response.errorAfterChunks) {
                    throw LlmException(response.error, statusCode = response.statusCode)
                }
            }
            response.error?.let { throw LlmException(it, statusCode = response.statusCode) }
        } catch (error: CancellationException) {
            cancelled = true
            throw error
        } catch (error: LlmException) {
            failure = error
            throw error
        } catch (error: Exception) {
            failure = LlmException(
                error.message ?: error::class.simpleName.orEmpty(),
                error,
            )
            throw error
        } finally {
            recordTrace(prompt, temperature, started, firstAt, output.toString(), failure, cancelled)
        }
    }

    override suspend fun complete(prompt: LlmPrompt, temperature: Float): String {
        if (!controller.enabled) return real.complete(prompt, temperature)
        val started = System.currentTimeMillis()
        var firstAt: Long? = null
        val output = StringBuilder()
        var failure: LlmException? = null
        var cancelled = false
        try {
            val response = controller.next(prompt, temperature)
                ?: throw LlmException("NO_MOCK_SCRIPT: label=${prompt.label}")
            if (response.ttftMs > 0L) delay(response.ttftMs)
            response.chunks.forEachIndexed { index, chunk ->
                if (response.chunkDelayMs > 0L && index > 0) delay(response.chunkDelayMs)
                if (chunk.isNotEmpty()) {
                    if (firstAt == null) firstAt = System.currentTimeMillis()
                    output.append(chunk)
                }
                if (response.error != null && index + 1 >= response.errorAfterChunks) {
                    throw LlmException(response.error, statusCode = response.statusCode)
                }
            }
            response.error?.let { throw LlmException(it, statusCode = response.statusCode) }
            return output.toString()
        } catch (error: CancellationException) {
            cancelled = true
            throw error
        } catch (error: LlmException) {
            failure = error
            throw error
        } catch (error: Exception) {
            failure = LlmException(
                error.message ?: error::class.simpleName.orEmpty(),
                error,
            )
            throw error
        } finally {
            recordTrace(prompt, temperature, started, firstAt, output.toString(), failure, cancelled)
        }
    }

    override suspend fun checkConnection(): Result<Unit> =
        if (controller.enabled) Result.success(Unit) else real.checkConnection()

    private fun recordTrace(
        prompt: LlmPrompt,
        temperature: Float,
        startedAt: Long,
        firstAt: Long?,
        rawOutput: String,
        error: LlmException?,
        cancelled: Boolean,
    ) {
        val finishedAt = System.currentTimeMillis()
        val trace = LlmTurnTrace(
            id = Ids.newId("trace"),
            createdAt = finishedAt,
            traceId = prompt.traceId,
            sessionId = prompt.sessionId,
            label = prompt.label,
            model = "mock",
            baseUrlHost = "mock",
            temperature = temperature,
            system = prompt.system.take(MAX_SYSTEM_CHARS),
            messages = prompt.messages.take(MAX_MESSAGES).map { message ->
                LlmTraceMessage(
                    role = message.role,
                    content = message.content.take(MAX_MESSAGE_CHARS),
                    imageCount = message.images.size,
                )
            },
            promptChars = prompt.system.length + prompt.messages.sumOf { it.content.length },
            rawOutput = rawOutput.take(MAX_OUTPUT_CHARS),
            ttftMs = firstAt?.let { (it - startedAt).coerceAtLeast(0L) },
            totalMs = (finishedAt - startedAt).coerceAtLeast(0L),
            statusCode = error?.statusCode,
            errorType = error?.let { it::class.simpleName },
            errorMessage = error?.message?.take(MAX_ERROR_CHARS),
            cancelled = cancelled,
        )
        runCatching { traces.record(trace) }
    }

    private companion object {
        const val MAX_SYSTEM_CHARS = 24_000
        const val MAX_MESSAGE_CHARS = 8_000
        const val MAX_MESSAGES = 40
        const val MAX_OUTPUT_CHARS = 24_000
        const val MAX_ERROR_CHARS = 500
    }
}
