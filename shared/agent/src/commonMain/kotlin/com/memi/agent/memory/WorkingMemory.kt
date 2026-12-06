package com.memi.agent.memory

import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ContextBudget
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole

/**
 * L0 工作记忆：只在内存中保留最近若干轮对话。
 * 硬上限按"轮"控制（一问一答算一轮），避免上下文膨胀。
 */
class WorkingMemory(
    private val maxTurns: Int = ContextBudget.MAX_WORKING_TURNS,
) {
    private val messages = ArrayDeque<ChatMessage>()

    fun hydrate(history: List<ChatMessage>) {
        if (messages.isEmpty()) messages.addAll(history)
        trim()
    }

    fun append(message: ChatMessage) {
        messages.addLast(message)
        trim()
    }

    fun snapshot(): List<ChatMessage> = messages.toList()

    fun userTurnCount(): Int = messages.count { it.role == MessageRole.USER }

    fun clear() = messages.clear()

    private fun trim() {
        // 丢掉没有对应提问的孤立回复，避免上下文从半句话开始
        while (messages.isNotEmpty() && messages.first().role != MessageRole.USER) {
            messages.removeFirstOrNull()
        }
        // 按轮裁剪：一轮可能有好几条气泡，按消息条数切会把上一轮挤掉。
        val kept = MessageProjection.lastTurns(messages.toList(), maxTurns)
        if (kept.size != messages.size) {
            messages.clear()
            messages.addAll(kept)
        }
    }
}
