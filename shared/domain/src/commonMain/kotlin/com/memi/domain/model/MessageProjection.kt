package com.memi.domain.model

/**
 * 消息的读取规则。
 *
 * 老链路（prompt 历史、巩固转写、朗读、记忆抽取）全部从这里取文本，不要各自读
 * `ChatMessage.content` 或 `blocks`——多形态一旦加进来，散落的读法就会各错一半。
 */
object MessageProjection {

    /** 老数据没有 blocks 时，按单个文本块解释。 */
    fun blocks(message: ChatMessage): List<MessageBlock> =
        message.blocks.ifEmpty { listOf(MessageBlock.Text(message.content)) }

    /** 纯文本内容，不包含任何占位符。 */
    fun text(message: ChatMessage): String =
        blocks(message)
            .filterIsInstance<MessageBlock.Text>()
            .joinToString(separator = "") { it.text }

    /**
     * 给 prompt 历史与会话巩固用的转写文本。
     *
     * 图片降级成 [IMAGE_PLACEHOLDER]，让模型知道「对方发过一张图」但看不到内容；
     * 贴纸降级成 `[贴纸:抱抱]` —— 它必须进转写，否则模型不知道自己上一轮已经贴过，
     * 会一轮接一轮地重复同一张。卡片是界面元素，不进对话转写，
     * 否则模型会学着自己给自己发卡片。
     */
    fun transcript(message: ChatMessage): String =
        blocks(message)
            .mapNotNull { block ->
                when (block) {
                    is MessageBlock.Text -> block.text
                    is MessageBlock.Image -> IMAGE_PLACEHOLDER
                    is MessageBlock.Sticker -> stickerPlaceholder(block.id)
                    else -> null
                }
            }
            .joinToString(separator = "")
            .trim()

    /** 表外的贴纸 id 只留一个泛称，不把模型编出来的 id 回灌给它。 */
    private fun stickerPlaceholder(id: String): String {
        val label = Stickers.byId(id)?.label ?: "贴纸"
        return "[贴纸:$label]"
    }

    /** 只有含文本块的消息才朗读；纯贴纸、纯卡片、纯图片都跳过。 */
    fun isSpeakable(message: ChatMessage): Boolean =
        blocks(message).any { it is MessageBlock.Text && it.text.isNotBlank() }

    /** 记忆抽取只认用户说出来的字，图片与贴纸不参与。 */
    fun isMemoryCandidate(message: ChatMessage): Boolean =
        message.role == MessageRole.USER && text(message).isNotBlank()

    /**
     * 按轮裁剪，只留最后 [turns] 轮。
     *
     * 一轮可能有多条气泡，所以不能按消息条数切——一次连发就会把上一轮整段挤掉，
     * 上下文突然少一半，模型会当成"对方没说过"。轮边界取用户消息：
     * 一条用户消息，到下一个用户消息之前的所有消息，都算同一轮。
     */
    fun lastTurns(messages: List<ChatMessage>, turns: Int): List<ChatMessage> {
        if (turns <= 0) return emptyList()
        val userIndices = messages.indices.filter { messages[it].role == MessageRole.USER }
        if (userIndices.size <= turns) return messages
        return messages.subList(userIndices[userIndices.size - turns], messages.size)
    }

    /** 卡片消息取载荷；普通消息返回 null。 */
    fun actionCard(message: ChatMessage): ActionCardPayload? =
        blocks(message)
            .filterIsInstance<MessageBlock.ActionCard>()
            .firstOrNull()
            ?.card

    const val IMAGE_PLACEHOLDER = "[图片]"
}
