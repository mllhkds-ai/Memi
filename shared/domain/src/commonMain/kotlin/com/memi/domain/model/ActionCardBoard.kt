package com.memi.domain.model

/**
 * 回执卡的「另一视角」：把散在聊天里的卡片按「要不要用户动手」重排。
 *
 * 放在 domain 而不是 UI，是因为这套判定要被两处共用：聊天页的角标和「事件」页的分组。
 * 两处各写一遍的话，「过期算不算待办」这种规则迟早会走偏；而且这里有明确的边界条件
 * （24 小时 TTL、取消键还挂着没），本来就该有单测。
 */
data class ActionCardEntry(
    val message: ChatMessage,
    val payload: ActionCardPayload,
) {
    /** 卡片自己的时间更准：确认之后卡片会更新，消息时间还停在创建那一刻。 */
    val occurredAt: Long get() = payload.createdAt.takeIf { it > 0L } ?: message.createdAt
}

data class ActionCardSections(
    val pending: List<ActionCardEntry>,
    val running: List<ActionCardEntry>,
    val history: List<ActionCardEntry>,
) {
    val total: Int get() = pending.size + running.size + history.size
    val isEmpty: Boolean get() = total == 0
}

object ActionCardBoard {

    /** 聊天里全部卡片，按发生时间倒序。 */
    fun entries(messages: List<ChatMessage>): List<ActionCardEntry> =
        messages.mapNotNull { message ->
            MessageProjection.actionCard(message)?.let { ActionCardEntry(message, it) }
        }.sortedByDescending { it.occurredAt }

    /**
     * 三段分组：
     * - **等你决定**：还来得及确认的待确认卡，是唯一一类「不点就永远停在那儿」的事；
     * - **正在进行**：还挂着取消键的倒计时，会自己结束，但用户可能想提前撤；
     * - **已经办过**：成功、失败、取消、过期，纯粹是记录。
     *
     * 过期的待确认卡不算待办——它可能还没被后台标成 EXPIRED，
     * 但按钮已经点不动了，继续摆在第一段只会让人白点一次。
     */
    fun sectioned(messages: List<ChatMessage>, now: Long): ActionCardSections {
        val entries = entries(messages)
        val pending = entries.filter { it.isStillPending(now) }
        val running = entries.filter {
            !it.isStillPending(now) && it.payload.actions.contains(CardAction.CANCEL_TIMER)
        }
        val claimed = (pending + running).map { it.message.id }.toSet()
        return ActionCardSections(
            pending = pending,
            running = running,
            history = entries.filterNot { it.message.id in claimed },
        )
    }

    /** 角标数字：只数「还来得及处理」的待确认卡。 */
    fun pendingCount(messages: List<ChatMessage>, now: Long): Int =
        entries(messages).count { it.isStillPending(now) }

    private fun ActionCardEntry.isStillPending(now: Long): Boolean =
        payload.state == ActionCardState.PENDING &&
            (payload.expiresAt ?: Long.MAX_VALUE) > now
}
