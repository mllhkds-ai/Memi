package com.memi.agent.card

import com.memi.domain.agent.AgentFacade
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.Ids
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.SystemTimeProvider
import com.memi.domain.model.TimeProvider
import com.memi.domain.model.expiredIfDue
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.TimerRepository

/** 一次卡片动作的结果；只有失败时才带一句给用户看的话。 */
data class CardActionResult(
    val success: Boolean,
    val message: String? = null,
)

/**
 * 卡片动作的唯一执行入口。
 *
 * 以前这些逻辑长在 ChatViewModel 里：确认写入、取消、取消倒计时、过期清算、响铃对账，
 * 全是"读卡片 → 调能力 → 写回卡片"。聊天页和事件页都要用，将来通知栏也要用，
 * 放在 ViewModel 里就等于每加一个入口复制一遍。
 *
 * 这里只负责**卡片状态机**和**调用能力**，不碰任何 UI 状态：
 * 加载中、错误提示、浮窗焦点仍然归 ViewModel。
 *
 * 每次状态变更都留一条 [AgentAuditType.CARD_STATE] 审计：
 * 排查"这张卡为什么没写进去"时，消息里只有最终状态，而这里能看到它走过的每一步。
 */
class ActionCardService(
    private val conversationRepository: ConversationRepository,
    private val agentFacade: AgentFacade,
    private val timerRepository: TimerRepository? = null,
    private val auditRepository: AgentAuditRepository? = null,
    private val time: TimeProvider = SystemTimeProvider,
) {

    /** 确认（或重试）把日历草稿写进去。失败时返回一句可展示的原因。 */
    suspend fun confirmCalendar(messageId: String): CardActionResult {
        val message = conversationRepository.messageById(messageId)
            ?: return CardActionResult(false, "这张卡找不到了")
        val payload = MessageProjection.actionCard(message)
            ?: return CardActionResult(false, "这张卡已经处理过了")
        val draft = payload.draft
            ?: return CardActionResult(false, "这张卡里没有可写入的内容")

        val outcome = agentFacade.confirmCalendarEvent(message.sessionId, draft)
        update(message, ActionCardFactory.calendarWrite(outcome, draft, time.nowMillis()))
        audit(
            sessionId = message.sessionId,
            action = if (payload.actions.contains(CardAction.RETRY)) "retry" else "confirm",
            kind = "calendar_write",
            success = outcome.success,
        )
        return CardActionResult(
            success = outcome.success,
            message = outcome.message.takeIf { !outcome.success },
        )
    }

    suspend fun cancelCalendar(messageId: String): Boolean {
        val message = conversationRepository.messageById(messageId) ?: return false
        val payload = MessageProjection.actionCard(message) ?: return false
        val draft = payload.draft ?: return false
        agentFacade.cancelCalendarEvent(message.sessionId, draft)
        update(message, ActionCardFactory.calendarCancelled(draft, time.nowMillis()))
        audit(message.sessionId, "cancel", "calendar_write", success = true)
        return true
    }

    /**
     * 撤掉一个已经排上的倒计时。
     *
     * 闹钟记录已经没了，说明它响过了：这时候不能再回"撤掉了"，
     * 只能把卡片改成"时间到了"——否则用户会以为是自己取消成功的。
     */
    suspend fun cancelTimer(messageId: String): Boolean {
        val message = conversationRepository.messageById(messageId) ?: return false
        val payload = MessageProjection.actionCard(message) ?: return false
        val notificationId = payload.refId?.toIntOrNull() ?: return false

        if (timerRepository?.byNotificationId(notificationId) == null) {
            update(message, firedTimerPayload(payload))
            audit(message.sessionId, "fired", "timer", success = true)
            return false
        }

        val cancelled = agentFacade.cancelTimer(notificationId)
        update(
            message,
            payload.copy(
                state = if (cancelled) ActionCardState.CANCELLED else ActionCardState.FAILED,
                title = if (cancelled) "好，撤掉了" else "没撤掉，再试一次",
                // 失败时把按钮留着：提示语说"再点一次"，按钮却没了就自相矛盾。
                actions = if (cancelled) emptyList() else payload.actions,
                failureReason = if (cancelled) null else "系统没有响应取消请求",
                nextStep = if (cancelled) null else "再点一次，或去系统设置里关掉提醒",
            ),
        )
        audit(message.sessionId, "cancel", "timer", success = cancelled)
        return cancelled
    }

    /** 把过了 TTL 的待确认卡标成过期。幂等，随时可以调。 */
    suspend fun expireDue(sessionId: String): Int {
        val now = time.nowMillis()
        var expired = 0
        scanCards(sessionId).forEach { (message, payload) ->
            val settled = payload.expiredIfDue(now)
            if (settled == payload) return@forEach
            update(message, settled)
            audit(message.sessionId, "expired", settled.kind.auditName(), success = false)
            expired++
        }
        return expired
    }

    /**
     * 让倒计时卡片跟上闹钟的真实状态：卡还挂着取消键、闹钟记录却没了的，就是响过了。
     *
     * 为什么不在响铃广播里改卡片：广播只拿得到 notificationId，不知道是哪条消息画的卡。
     * 两边一对就够了。
     */
    suspend fun reconcileTimers(sessionId: String): Int {
        val repository = timerRepository ?: return 0
        var reconciled = 0
        scanCards(sessionId).forEach { (message, payload) ->
            if (!payload.isArmedTimer()) return@forEach
            val notificationId = payload.refId?.toIntOrNull() ?: return@forEach
            if (runCatching { repository.byNotificationId(notificationId) }.getOrNull() != null) {
                return@forEach
            }
            update(message, firedTimerPayload(payload))
            audit(message.sessionId, "fired", "timer", success = true)
            reconciled++
        }
        return reconciled
    }

    /** 还活着的待确认卡（用于冷启动时浮出来一次）。 */
    suspend fun latestPending(sessionId: String): ChatMessage? {
        val now = time.nowMillis()
        return scanCards(sessionId)
            .filter { (_, payload) -> payload.isStillPending(now) }
            .maxByOrNull { it.first.createdAt }
            ?.first
    }

    /** 还有没有挂着"取消提醒"的卡；没有就不用再轮询对账了。 */
    suspend fun hasArmedTimers(sessionId: String): Boolean =
        scanCards(sessionId).any { (_, payload) -> payload.isArmedTimer() }

    private suspend fun scanCards(sessionId: String): List<Pair<ChatMessage, ActionCardPayload>> =
        runCatching {
            conversationRepository.messagesFor(sessionId, SCAN_LIMIT)
                .mapNotNull { message ->
                    MessageProjection.actionCard(message)?.let { message to it }
                }
        }.getOrDefault(emptyList())

    private suspend fun update(message: ChatMessage, payload: ActionCardPayload) {
        runCatching {
            conversationRepository.updateMessage(ChatMessages.withCard(message, payload))
        }
    }

    private suspend fun audit(sessionId: String, action: String, kind: String, success: Boolean) {
        val repository = auditRepository ?: return
        runCatching {
            repository.record(
                AgentAuditEntry(
                    id = Ids.newId("audit"),
                    type = AgentAuditType.CARD_STATE,
                    toolId = "card",
                    detail = "$kind:$action",
                    success = success,
                    createdAt = time.nowMillis(),
                    sessionId = sessionId,
                ),
            )
        }
    }

    /** 倒计时响过之后卡片该长的样子：按钮必须清掉，否则等于让用户取消一件已经发生的事。 */
    private fun firedTimerPayload(payload: ActionCardPayload): ActionCardPayload = payload.copy(
        state = ActionCardState.SUCCESS,
        title = "时间到了，我叫过你了",
        actions = emptyList(),
        failureReason = null,
        nextStep = null,
    )

    private fun ActionCardPayload.isArmedTimer(): Boolean =
        kind == com.memi.domain.model.ActionCardKind.TIMER &&
            actions.contains(CardAction.CANCEL_TIMER)

    private fun ActionCardPayload.isStillPending(now: Long): Boolean =
        state == ActionCardState.PENDING && (expiresAt ?: Long.MAX_VALUE) > now

    private fun com.memi.domain.model.ActionCardKind.auditName(): String = when (this) {
        com.memi.domain.model.ActionCardKind.TIMER -> "timer"
        com.memi.domain.model.ActionCardKind.CALENDAR_WRITE -> "calendar_write"
        com.memi.domain.model.ActionCardKind.GOAL_DONE -> "goal_done"
        com.memi.domain.model.ActionCardKind.CALENDAR_QUERY -> "calendar_query"
        com.memi.domain.model.ActionCardKind.DAILY_REVIEW -> "daily_review"
    }

    private companion object {
        const val SCAN_LIMIT = 200
    }
}
