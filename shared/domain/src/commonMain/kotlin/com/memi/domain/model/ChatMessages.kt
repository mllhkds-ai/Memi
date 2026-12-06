package com.memi.domain.model

/**
 * 消息工厂。
 *
 * 唯一职责是让 `content` 与 `blocks` 保持一致——这两个字段是同一份内容的两种视图，
 * 手写其中一个迟早会漂移。除老数据的迁移路径外，新代码不要直接构造 [ChatMessage]。
 */
object ChatMessages {

    fun text(
        id: String,
        sessionId: String,
        role: MessageRole,
        text: String,
        createdAt: Long,
        turnId: String = id,
        burstIndex: Int = 0,
        status: MessageStatus = MessageStatus.SENT,
    ): ChatMessage = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        content = text,
        createdAt = createdAt,
        status = status,
        blocks = listOf(MessageBlock.Text(text)),
        turnId = turnId,
        burstIndex = burstIndex,
    )

    fun image(
        id: String,
        sessionId: String,
        role: MessageRole,
        image: MessageBlock.Image,
        createdAt: Long,
        caption: String? = null,
        turnId: String = id,
        burstIndex: Int = 0,
        status: MessageStatus = MessageStatus.SENT,
    ): ChatMessage {
        val text = caption?.trim().orEmpty()
        return ChatMessage(
            id = id,
            sessionId = sessionId,
            role = role,
            content = text,
            createdAt = createdAt,
            status = status,
            blocks = buildList {
                add(image)
                if (text.isNotEmpty()) add(MessageBlock.Text(text))
            },
            turnId = turnId,
            burstIndex = burstIndex,
        )
    }

    fun sticker(
        id: String,
        sessionId: String,
        role: MessageRole,
        stickerId: String,
        createdAt: Long,
        turnId: String = id,
        burstIndex: Int = 0,
        status: MessageStatus = MessageStatus.SENT,
    ): ChatMessage = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        content = "",
        createdAt = createdAt,
        status = status,
        blocks = listOf(MessageBlock.Sticker(stickerId)),
        turnId = turnId,
        burstIndex = burstIndex,
    )

    fun card(
        id: String,
        sessionId: String,
        role: MessageRole = MessageRole.ASSISTANT,
        payload: ActionCardPayload,
        createdAt: Long,
        turnId: String = id,
        burstIndex: Int = 0,
        status: MessageStatus = MessageStatus.SENT,
    ): ChatMessage = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        content = "",
        createdAt = createdAt,
        status = status,
        blocks = listOf(MessageBlock.ActionCard(payload)),
        turnId = turnId,
        burstIndex = burstIndex,
    )

    /**
     * 只改卡片状态，保留消息 id、时间与顺序。
     * 卡片以外的 block 原样保留，避免以后一条消息带多块时被误删。
     */
    fun withCard(message: ChatMessage, payload: ActionCardPayload): ChatMessage =
        message.copy(
            blocks = message.blocks.map { block ->
                if (block is MessageBlock.ActionCard) MessageBlock.ActionCard(payload) else block
            },
        )
}
