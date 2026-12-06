package com.memi.domain.diagnostics

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class LlmTraceMessage(
    val role: String,
    val content: String,
    val imageCount: Int = 0,
)

/**
 * 一轮大模型调用的完整现场。
 *
 * 这是唯一允许保存 Prompt 和回复原文的诊断数据：调"像不像真人"必须看模型
 * 实际收到了什么、又原样吐出了什么。因此它只落本机私有目录，默认不进入
 * 诊断包；导出必须由用户显式勾选。
 *
 * 图片只记数量，不存 data URL：一张图 base64 上百 KB，存进 trace 会让文件
 * 迅速膨胀，而调语气/长度/格式时文本已经够了。重放时图片会被省略。
 */
@Serializable
data class LlmTurnTrace(
    val id: String,
    val createdAt: Long,
    /** 对话轮的 id；与 chat_message.turn_id 对应，便于回看最终落库的气泡。 */
    val traceId: String? = null,
    val sessionId: String? = null,
    /** chat / repair / route / summary / connection / replay。 */
    val label: String = "chat",
    val model: String,
    val baseUrlHost: String = "",
    val temperature: Float,
    val system: String,
    val messages: List<LlmTraceMessage> = emptyList(),
    val promptChars: Int = 0,
    val rawOutput: String = "",
    val ttftMs: Long? = null,
    val totalMs: Long = 0L,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val statusCode: Int? = null,
    val errorType: String? = null,
    val errorMessage: String? = null,
    val cancelled: Boolean = false,
)

interface LlmTraceStore {
    val traces: StateFlow<List<LlmTurnTrace>>

    /** 同步写一条；实现必须自己吞掉 IO 异常，不能影响对话。 */
    fun record(trace: LlmTurnTrace)

    suspend fun loadPersisted()

    suspend fun clear()

    suspend fun exportJsonl(): String
}
