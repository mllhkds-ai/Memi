package com.memi.network

import com.memi.domain.model.ModelCatalog
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.speech.SpeechToText
import com.memi.domain.speech.TextToSpeech
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * DeepSeek 独立语音接口封装。
 * ASR: POST /v1/tools/asr，multipart 的 file 字段，16-bit PCM WAV / Ogg Opus。
 * TTS: POST /v1/tools/tts，JSON body，返回 wav 字节流。
 * 与 Chat Completions 共用同一把 API Key 与 baseUrl（默认 https://api.deepseek.com）。
 */
class DeepSeekSpeechGateway(
    private val settingsRepository: SettingsRepository,
    private val httpClient: HttpClient,
) : SpeechToText, TextToSpeech {

    private val json = Json { ignoreUnknownKeys = true }

    override val isConfigured: Boolean
        get() = settingsRepository.settings.value.hasApiKey

    override suspend fun transcribe(wav: ByteArray, fileName: String): Result<String> {
        if (!isDeepSeekEndpoint()) {
            return Result.failure(IllegalStateException("语音识别目前只支持 DeepSeek"))
        }
        val apiKey = currentApiKey()
            ?: return Result.failure(IllegalStateException("还没有配置 API Key"))
        if (wav.isEmpty()) return Result.failure(IllegalArgumentException("没有录到声音"))
        return runCatching {
            val response = httpClient.post(toolUrl("tools/asr")) {
                header(HttpHeaders.Authorization, "Bearer $apiKey")
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append(
                                "file",
                                wav,
                                Headers.build {
                                    append(
                                        HttpHeaders.ContentDisposition,
                                        ContentDisposition.File
                                            .withParameter(ContentDisposition.Parameters.Name, "file")
                                            .withParameter(ContentDisposition.Parameters.FileName, fileName)
                                            .toString(),
                                    )
                                    append(HttpHeaders.ContentType, "audio/wav")
                                },
                            )
                        },
                    ),
                )
            }
            val raw = response.bodyAsText()
            if (!response.status.isSuccess()) {
                throw IllegalStateException(toolError(response.status, raw, "识别失败"))
            }
            val text = runCatching {
                json.parseToJsonElement(raw).jsonObject["text"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (text.isNullOrBlank()) throw IllegalStateException("没听清，再说一次试试？")
            text
        }
    }

    override suspend fun synthesize(text: String, voiceId: String): Result<ByteArray> {
        if (!isDeepSeekEndpoint()) {
            return Result.failure(IllegalStateException("语音合成目前只支持 DeepSeek"))
        }
        val apiKey = currentApiKey()
            ?: return Result.failure(IllegalStateException("还没有配置 API Key"))
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("没有可朗读的内容"))
        return runCatching {
            val body = buildString {
                append("{\"text\":")
                append(json.encodeToString(trimmed))
                append(",\"voice_id\":\"").append(voiceId).append("\",\"format\":\"wav\"}")
            }
            val response = httpClient.post(toolUrl("tools/tts")) {
                header(HttpHeaders.Authorization, "Bearer $apiKey")
                setBody(TextContent(body, ContentType.Application.Json))
            }
            if (!response.status.isSuccess()) {
                val raw = response.bodyAsText()
                throw IllegalStateException(toolError(response.status, raw, "朗读失败"))
            }
            val bytes = response.bodyAsBytes()
            if (bytes.isEmpty()) throw IllegalStateException("朗读没有返回声音，稍后再试")
            bytes
        }
    }

    private fun isDeepSeekEndpoint(): Boolean =
        ModelCatalog.isDeepSeekEndpoint(settingsRepository.settings.value.baseUrl)

    /** 与对话共用同一把 Key，同样受"Key 绑定主机"约束。 */
    private suspend fun currentApiKey(): String? =
        settingsRepository.apiKeyForHost(ModelCatalog.hostOf(settingsRepository.settings.value.baseUrl))

    private fun toolUrl(path: String): String {
        val base = settingsRepository.settings.value.baseUrl
            .trim().removeSuffix("/")
            .removeSuffix("/chat/completions")
            .removeSuffix("/v1")
            .removeSuffix("/")
        return "$base/v1/$path"
    }

    private fun toolError(status: HttpStatusCode, body: String, fallback: String): String {
        val detail = runCatching {
            json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.take(120)
        val summary = when (status.value) {
            400 -> "音频格式不对或内容审核未通过"
            401, 403 -> "API Key 无效或没有语音权限"
            413 -> "录音太长了（最多 8 MiB）"
            429 -> "请求太频繁，稍后再试"
            in 500..599 -> "语音服务暂时不可用"
            else -> fallback
        }
        return if (detail.isNullOrBlank()) summary else "$summary：$detail"
    }
}
