package com.memi.network

import com.aallam.openai.api.chat.ChatCompletionRequest
import com.aallam.openai.api.chat.ChatMessage
import com.aallam.openai.api.chat.ChatRole
import com.aallam.openai.api.chat.Effort
import com.aallam.openai.api.chat.ImagePart
import com.aallam.openai.api.chat.TextPart
import com.aallam.openai.api.exception.OpenAIAPIException
import com.aallam.openai.api.exception.OpenAIHttpException
import com.aallam.openai.api.exception.OpenAIIOException
import com.aallam.openai.api.exception.OpenAIServerException
import com.aallam.openai.api.http.Timeout
import com.aallam.openai.api.logging.LogLevel
import com.aallam.openai.api.model.ModelId
import com.aallam.openai.client.LoggingConfig
import com.aallam.openai.client.OpenAI
import com.aallam.openai.client.OpenAIConfig
import com.aallam.openai.client.OpenAIHost
import com.aallam.openai.client.RetryStrategy
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.diagnostics.LlmTraceMessage
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.diagnostics.LlmTurnTrace
import com.memi.domain.model.AppSettings
import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmException
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.ModelCatalog
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.telemetry.LlmUsage
import com.memi.domain.telemetry.LlmUsageSink
import com.memi.domain.telemetry.NoopLlmUsageSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * OpenAI Chat Completions 兼容端点（DeepSeek / OpenAI / Moonshot 等）。
 *
 * 协议细节（SSE、分块解析、错误体、重试）交给 openai-kotlin，
 * 这里只做三件事：把设置映射成客户端配置、把 LlmPrompt 映射成请求、把异常翻译成人话。
 */
class OpenAiCompatibleLanguageModel(
    private val settingsRepository: SettingsRepository,
    private val usageSink: LlmUsageSink = NoopLlmUsageSink,
    private val traceStore: LlmTraceStore? = null,
) : LanguageModel {

    private val clientMutex = Mutex()
    private var cachedKey: ClientKey? = null
    private var cachedClient: OpenAI? = null

    override val isConfigured: Boolean
        get() = settingsRepository.settings.value.hasApiKey

    override fun stream(prompt: LlmPrompt, temperature: Float): Flow<String> = flow {
        val config = settingsRepository.settings.value
        val apiKey = requireApiKey(config.baseUrl)
        val client = clientFor(config, apiKey)
        val startedAt = now()
        var firstChunkAt: Long? = null
        val raw = StringBuilder()

        try {
            client.chatCompletions(request(config, prompt, temperature)).collect { chunk ->
                val delta = chunk.choices.firstOrNull()?.delta?.content
                if (!delta.isNullOrEmpty()) {
                    if (firstChunkAt == null) firstChunkAt = now()
                    raw.appendBounded(delta)
                    emit(delta)
                }
            }
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = firstChunkAt,
                rawOutput = raw.toString(),
                error = null,
                usage = null,
            )
        } catch (e: CancellationException) {
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = firstChunkAt,
                rawOutput = raw.toString(),
                error = null,
                usage = null,
                cancelled = true,
            )
            throw e
        } catch (e: Exception) {
            val translated = e.asLlmException()
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = firstChunkAt,
                rawOutput = raw.toString(),
                error = translated,
                usage = null,
            )
            throw translated
        }
    }

    override suspend fun complete(prompt: LlmPrompt, temperature: Float): String {
        val config = settingsRepository.settings.value
        val apiKey = requireApiKey(config.baseUrl)
        val startedAt = now()

        val completion = try {
            clientFor(config, apiKey).chatCompletion(request(config, prompt, temperature))
        } catch (e: CancellationException) {
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = null,
                rawOutput = "",
                error = null,
                usage = null,
                cancelled = true,
            )
            throw e
        } catch (e: Exception) {
            val translated = e.asLlmException()
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = null,
                rawOutput = "",
                error = translated,
                usage = null,
            )
            throw translated
        }

        recordUsage(config, completion.usage)
        val content = runCatching { completion.choices.firstOrNull()?.message?.content }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        if (content == null) {
            val error = LlmException("模型没有返回正文")
            recordTrace(
                config = config,
                prompt = prompt,
                temperature = temperature,
                startedAt = startedAt,
                firstChunkAt = null,
                rawOutput = "",
                error = error,
                usage = completion.usage,
            )
            throw error
        }
        recordTrace(
            config = config,
            prompt = prompt,
            temperature = temperature,
            startedAt = startedAt,
            firstChunkAt = null,
            rawOutput = content,
            error = null,
            usage = completion.usage,
        )
        return content
    }

    /**
     * 调试现场只落本机，失败不能影响对话。Prompt/回复原文在
     * [LlmTurnTrace] 里；诊断日志只记长度、耗时、状态。
     */
    private fun recordTrace(
        config: AppSettings,
        prompt: LlmPrompt,
        temperature: Float,
        startedAt: Long,
        firstChunkAt: Long?,
        rawOutput: String,
        error: LlmException?,
        usage: com.aallam.openai.api.core.Usage?,
        cancelled: Boolean = false,
    ) {
        val finishedAt = now()
        val promptChars = prompt.system.length + prompt.messages.sumOf { it.content.length }
        val trace = LlmTurnTrace(
            id = Ids.newId("trace"),
            createdAt = finishedAt,
            traceId = prompt.traceId,
            sessionId = prompt.sessionId,
            label = prompt.label,
            model = config.model.ifBlank { AppSettings.DEFAULT_MODEL },
            baseUrlHost = ModelCatalog.hostOf(config.baseUrl).orEmpty(),
            temperature = temperature,
            system = prompt.system,
            messages = prompt.messages.take(MAX_TRACE_MESSAGES).map { message ->
                LlmTraceMessage(
                    role = message.role,
                    content = message.content.take(MAX_TRACE_MESSAGE_CHARS),
                    imageCount = message.images.size,
                )
            },
            promptChars = promptChars,
            rawOutput = rawOutput.take(MAX_TRACE_OUTPUT_CHARS),
            ttftMs = firstChunkAt?.let { (it - startedAt).coerceAtLeast(0L) },
            totalMs = (finishedAt - startedAt).coerceAtLeast(0L),
            promptTokens = usage?.promptTokens,
            completionTokens = usage?.completionTokens,
            statusCode = error?.statusCode,
            errorType = error?.let { it::class.simpleName },
            errorMessage = error?.message?.take(MAX_TRACE_ERROR_CHARS),
            cancelled = cancelled,
        )
        try {
            traceStore?.record(trace)
        } catch (_: Exception) {
            // 调试现场写失败不能影响对话。
        }
        val attributes = mapOf(
            "label" to prompt.label,
            "model" to trace.model,
            "trace" to (prompt.traceId?.take(16) ?: "-"),
            "promptChars" to promptChars.toString(),
            "outputChars" to rawOutput.length.toString(),
            "ttftMs" to (trace.ttftMs?.toString() ?: "-"),
            "totalMs" to trace.totalMs.toString(),
            "status" to (error?.statusCode?.toString() ?: "ok"),
            "cancelled" to cancelled.toString(),
        )
        if (error != null) {
            Diagnostics.error("llm.call.failed", error, attributes)
        } else {
            Diagnostics.info("llm.call", attributes)
        }
    }

    private fun StringBuilder.appendBounded(delta: String) {
        if (length >= MAX_TRACE_OUTPUT_CHARS) return
        val room = MAX_TRACE_OUTPUT_CHARS - length
        append(if (delta.length <= room) delta else delta.take(room))
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /**
     * 只有非流式调用拿得到 usage；流式路径的 ChatChunk 里没有 usage 字段，
     * 所以这里不落估算值，宁可空着也不要污染命中率口径。
     */
    private fun recordUsage(
        config: AppSettings,
        usage: com.aallam.openai.api.core.Usage?,
    ) {
        if (usage == null) return
        try {
            usageSink.record(
                LlmUsage(
                    label = "complete",
                    model = config.model.ifBlank { AppSettings.DEFAULT_MODEL },
                    promptTokens = usage.promptTokens,
                    completionTokens = usage.completionTokens,
                ),
            )
        } catch (_: Exception) {
            // 观测失败不影响回复。
        }
    }

    override suspend fun checkConnection(): Result<Unit> = try {
        if (!isConfigured) {
            Result.failure(LlmException("还没有配置 API Key"))
        } else {
            val probe = LlmPrompt(
                system = "你是一个连通性检查助手，只回复一个词。",
                messages = listOf(com.memi.domain.model.LlmMessage(role = "user", content = "只回复：ok")),
                label = "connection",
            )
            val reply = complete(probe, temperature = 0f)
            if (reply.isBlank()) Result.failure(LlmException("模型返回为空")) else Result.success(Unit)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * 只在 Key 绑定的主机与当前 Base URL 一致时才取出密钥。
     * 改了地址就必须重新填，防止配置被改后密钥被悄悄送到别的服务器。
     */
    private suspend fun requireApiKey(baseUrl: String): String {
        val host = ModelCatalog.hostOf(baseUrl)
        settingsRepository.apiKeyForHost(host)?.let { return it }
        if (settingsRepository.apiKey() != null) {
            throw LlmException("Base URL 换了，为安全起见请重新填写 API Key")
        }
        throw LlmException("还没有配置 API Key，先到设置里填一下吧")
    }

    private suspend fun clientFor(config: AppSettings, apiKey: String): OpenAI = clientMutex.withLock {
        val key = ClientKey(baseUrl = normalizeBaseUrl(config.baseUrl), apiKey = apiKey)
        cachedClient?.let { existing ->
            if (cachedKey == key) return@withLock existing
            try {
                existing.close()
            } catch (_: Exception) {
                // 旧客户端关不掉也不阻塞新建。
            }
        }

        val created = OpenAI(
            OpenAIConfig(
                token = apiKey,
                host = OpenAIHost(baseUrl = key.baseUrl),
                timeout = Timeout(
                    request = 300.seconds,
                    connect = 30.seconds,
                    socket = 180.seconds,
                ),
                retry = RetryStrategy(maxRetries = 1),
                logging = LoggingConfig(logLevel = LogLevel.None),
            ),
        )
        cachedKey = key
        cachedClient = created
        created
    }

    private fun request(
        config: AppSettings,
        prompt: LlmPrompt,
        temperature: Float,
    ): ChatCompletionRequest = ChatCompletionRequest(
        model = ModelId(config.model.ifBlank { AppSettings.DEFAULT_MODEL }),
        messages = buildList {
            add(ChatMessage.System(prompt.system))
            prompt.messages.forEach { message -> add(message.toChatMessage()) }
        },
        temperature = temperature.toDouble(),
        // DeepSeek 的 V4 模型默认开思考。陪伴型对话不需要，除非用户在设置里主动打开。
        reasoningEffort = if (isDeepSeek(config.baseUrl) && !config.enableThinking) {
            Effort("none")
        } else {
            null
        },
    )

    /**
     * 纯文本走单字符串内容，带图才升级成 content parts。
     *
     * 不能所有消息一律用 parts：不少兼容端点（含部分国产服务）只认字符串内容，
     * 收到数组会直接报 400。图片只可能出现在用户消息上，所以这里也只给
     * user 用列表形式，其余角色保持原样。
     */
    private fun LlmMessage.toChatMessage(): ChatMessage {
        if (images.isEmpty()) {
            return ChatMessage(role = role.toChatRole(), content = content)
        }
        if (role.toChatRole() != ChatRole.User) {
            return ChatMessage(role = role.toChatRole(), content = content)
        }
        return ChatMessage.User(
            content = buildList {
                if (content.isNotBlank()) add(TextPart(content))
                images.forEach { add(ImagePart(url = it, detail = IMAGE_DETAIL)) }
            },
        )
    }

    private fun String.toChatRole(): ChatRole = when (lowercase()) {
        "system" -> ChatRole.System
        "assistant", "model" -> ChatRole.Assistant
        else -> ChatRole.User
    }

    private fun isDeepSeek(baseUrl: String): Boolean = ModelCatalog.isDeepSeekEndpoint(baseUrl)

    /**
     * openai-kotlin 要求 baseUrl 以 `/` 结尾；同时容忍用户直接粘贴完整 endpoint。
     */
    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim()
            .ifBlank { AppSettings.DEFAULT_BASE_URL }
            .removeSuffix("/")
            .removeSuffix("/chat/completions")
            .removeSuffix("/")
        return "$trimmed/"
    }

    private fun Throwable.asLlmException(): LlmException {
        if (this is LlmException) return this
        return when (this) {
            is OpenAIAPIException -> LlmException(
                message = humanReadableError(statusCode, message),
                cause = this,
                statusCode = statusCode,
            )
            is OpenAIServerException -> LlmException("模型服务暂时不可用，稍后再试", this)
            is OpenAIHttpException -> LlmException("连不上模型服务，检查网络或代理后再试", this)
            is OpenAIIOException -> LlmException("连接中断了，再试一次？", this)
            else -> LlmException(message ?: "模型请求失败", this)
        }
    }

    private fun humanReadableError(status: Int, detail: String?): String {
        val raw = detail?.trim()
        // 400 里最常见、也最需要人话的就是"这个模型不收图片"。
        // 各家的措辞不一样，用几个关键字兜一遍，剩下的原样贴出来。
        if (status == 400 && raw != null && VISION_REJECT_HINTS.any { raw.contains(it, ignoreCase = true) }) {
            return "这个模型看不了图，换一个支持图片的模型再发（设置里选带「看图」字样的那个）"
        }
        val summary = when (status) {
            401, 403 -> "API Key 无效或没有权限"
            404 -> "接口地址不对，检查 Base URL（DeepSeek 用 https://api.deepseek.com）"
            429 -> "请求太频繁，或额度已用完"
            in 500..599 -> "模型服务暂时不可用（HTTP $status）"
            else -> "请求失败（HTTP $status）"
        }
        val text = raw?.take(120)
        return if (text.isNullOrBlank() || text == summary) summary else "$summary：$text"
    }

    private data class ClientKey(val baseUrl: String, val apiKey: String)

    private companion object {
        /** auto 让服务端自己按内容挑分辨率，比写死 low/high 更省心。 */
        const val IMAGE_DETAIL = "auto"

        /** 服务端拒绝图片输入时常见的措辞，用来把 400 翻译成一句能照做的话。 */
        val VISION_REJECT_HINTS = listOf("image", "vision", "multimodal", "图片", "图像")

        /** 调试现场的体积上限：单条 trace 不能把私有目录撑爆。 */
        const val MAX_TRACE_MESSAGES = 48
        const val MAX_TRACE_MESSAGE_CHARS = 8_000
        const val MAX_TRACE_OUTPUT_CHARS = 80_000
        const val MAX_TRACE_ERROR_CHARS = 1_000
    }
}
