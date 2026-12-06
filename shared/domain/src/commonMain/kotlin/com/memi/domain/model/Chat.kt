package com.memi.domain.model

import kotlinx.serialization.Serializable

enum class MessageRole { USER, ASSISTANT, SYSTEM }

enum class MessageStatus { SENDING, SENT, FAILED }

@Serializable
data class ChatMessage(
    val id: String,
    val sessionId: String,
    val role: MessageRole,
    /**
     * 文本投影，可为空串。
     *
     * 记忆抽取、朗读、巩固、日期分段仍只读这个字段，所以它必须永远等于
     * 所有 [MessageBlock.Text] 的拼接；非文本消息（图片 / 贴纸 / 卡片）为空。
     * 需要完整内容时用 [MessageProjection]，不要直接猜。
     */
    val content: String,
    val createdAt: Long,
    val status: MessageStatus = MessageStatus.SENT,
    /** 空列表表示老数据，等价于「单个文本块」。 */
    val blocks: List<MessageBlock> = emptyList(),
    /** 一轮对话的标识。连发的一组消息共享同一个 turnId；老数据自成一轮。 */
    val turnId: String = id,
    /** 轮内序号，从 0 开始。 */
    val burstIndex: Int = 0,
)

@Serializable
data class ChatSession(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val consolidatedUntil: Long = 0L,
)
