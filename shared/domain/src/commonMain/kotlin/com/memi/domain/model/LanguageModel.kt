package com.memi.domain.model

import kotlinx.coroutines.flow.Flow

/**
 * 一条要发给模型的消息。
 *
 * [images] 是内联的 data URL（`data:image/jpeg;base64,...`），不是本地路径——
 * 模型服务读不到设备上的文件。只有当前这一轮会带图：历史里的图片统一降级成
 * `[图片]` 占位（见 [MessageProjection.transcript]），既省 token，也避免每轮
 * 都重传一遍几万字节的 base64。
 */
data class LlmMessage(
    val role: String,
    val content: String,
    val images: List<String> = emptyList(),
)

data class LlmPrompt(
    val system: String,
    val messages: List<LlmMessage>,
    /** 对话轮 id：调试 trace 与落库消息靠它对齐。 */
    val traceId: String? = null,
    val sessionId: String? = null,
    /** 用途分类，便于调试页区分主对话与重写/路由/摘要。 */
    val label: String = "chat",
)

/**
 * 端云无关的语言模型边界。Android 首版用 OpenAI 兼容的云端流式实现，
 * 未来可以在不改 Agent 的前提下替换为端侧小模型。
 */
interface LanguageModel {
    val isConfigured: Boolean

    fun stream(prompt: LlmPrompt, temperature: Float = 0.8f): Flow<String>

    suspend fun complete(prompt: LlmPrompt, temperature: Float = 0.5f): String

    suspend fun checkConnection(): Result<Unit>
}

class LlmException(
    message: String,
    cause: Throwable? = null,
    val statusCode: Int? = null,
) : Exception(message, cause)
