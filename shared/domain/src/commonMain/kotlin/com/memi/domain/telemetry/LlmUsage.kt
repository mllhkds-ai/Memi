package com.memi.domain.telemetry

/**
 * 一次模型调用的用量记录。
 *
 * 目前只有非流式调用（complete）能拿到真实 token 数：openai-kotlin 4.1.0 的 `Usage`
 * 只暴露 prompt/completion/total，流式响应的 `ChatChunk` 干脆没有 usage 字段，
 * 也没有 DeepSeek 的 `prompt_cache_hit_tokens`。所以 [cachedTokens] 先留空，
 * 等客户端库或端点补齐后再填，不要在埋点里塞估算值。
 */
data class LlmUsage(
    /** 调用来源，例如 chat / repair / consolidate / check。 */
    val label: String,
    val model: String,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val cachedTokens: Int? = null,
) {
    val totalTokens: Int?
        get() = if (promptTokens == null && completionTokens == null) {
            null
        } else {
            (promptTokens ?: 0) + (completionTokens ?: 0)
        }
}

fun interface LlmUsageSink {
    fun record(usage: LlmUsage)
}

/** 默认空实现，保证 domain/network 在没有埋点实现时照常工作。 */
object NoopLlmUsageSink : LlmUsageSink {
    override fun record(usage: LlmUsage) = Unit
}
