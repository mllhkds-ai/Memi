package com.memi.agent.generation

import com.memi.domain.model.LlmPrompt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一次请求的「可缓存前缀」度量结果。
 *
 * [reusedChars] 是与上一次请求逐字重合的前缀长度，[totalChars] 是本次请求的全部字符数。
 * 服务端（DeepSeek / OpenAI）的上下文缓存按 token 前缀生效，字符前缀是一个非常接近的代理指标：
 * 它正好衡量「我们有没有把稳定内容放在前面」这件事，也就是本轮重构要优化的变量。
 */
data class PromptCacheReport(
    val sessionId: String,
    val totalChars: Int,
    val reusedChars: Int,
    val totalMessages: Int,
    val reusedMessages: Int,
) {
    val reuseRatio: Float
        get() = if (totalChars <= 0) 0f else reusedChars.toFloat() / totalChars
}

/**
 * 本地前缀复用度量。
 *
 * 为什么不用服务端的 `prompt_cache_hit_tokens`：openai-kotlin 4.1.0 的 `Usage` 只有
 * prompt/completion/total 三个字段，流式响应的 `ChatChunk` 甚至没有 usage，DeepSeek 返回的
 * 缓存命中字段会在反序列化时被直接丢掉。所以先在本机算「前缀复用率」——它衡量的是我们能控制
 * 的那一半，且与服务端命中率高度相关；等升级客户端库之后再补真实计费口径。
 */
class PromptCacheMeter(
    private val onReport: (PromptCacheReport) -> Unit = {},
    private val maxSessions: Int = 8,
) {
    private val lastPrompts = LinkedHashMap<String, LlmPrompt>()
    private val mutex = Mutex()

    suspend fun record(sessionId: String, prompt: LlmPrompt): PromptCacheReport = mutex.withLock {
        val previous = lastPrompts[sessionId]
        lastPrompts[sessionId] = prompt
        trim()

        val current = prompt.segments()
        val old = previous?.segments()
        val (reusedChars, reusedMessages) = commonPrefix(old ?: emptyList(), current)
        val report = PromptCacheReport(
            sessionId = sessionId,
            totalChars = current.sumOf { it.length },
            reusedChars = reusedChars,
            totalMessages = current.size,
            reusedMessages = reusedMessages,
        )
        runCatching { onReport(report) }
        report
    }

    private fun trim() {
        while (lastPrompts.size > maxSessions) {
            val oldest = lastPrompts.keys.firstOrNull() ?: return
            lastPrompts.remove(oldest)
        }
    }

    /**
     * 逐段比较，遇到第一处不同就停：这才是服务端缓存真正覆盖的范围。
     * 返回 (复用字符数, 完全复用的消息段数)。
     */
    private fun commonPrefix(previous: List<String>, current: List<String>): Pair<Int, Int> {
        var chars = 0
        var messages = 0
        val size = minOf(previous.size, current.size)
        for (index in 0 until size) {
            val old = previous[index]
            val now = current[index]
            if (old == now) {
                chars += now.length
                messages++
                continue
            }
            chars += matchingPrefixLength(old, now)
            break
        }
        return chars to messages
    }

    private fun matchingPrefixLength(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var index = 0
        while (index < limit && a[index] == b[index]) index++
        return index
    }

    private fun LlmPrompt.segments(): List<String> = buildList {
        add(system)
        messages.forEach { add(it.content) }
    }
}
