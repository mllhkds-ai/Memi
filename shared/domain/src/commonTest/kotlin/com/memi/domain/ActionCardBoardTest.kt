package com.memi.domain

import com.memi.domain.model.ActionCardBoard
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.MessageRole
import com.memi.domain.model.expiredIfDue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「事件」页的分组规则。
 *
 * 这几条边界最容易被改坏：过期还算不算待办、挂着取消键的算不算记录、
 * 卡片时间和消息时间该信哪个。所以放在 domain 里用单测钉住，UI 只负责画。
 */
class ActionCardBoardTest {

    private val now = 1_700_000_000_000L

    private fun message(
        id: String,
        createdAt: Long,
        kind: ActionCardKind,
        state: ActionCardState,
        actions: List<CardAction> = emptyList(),
        expiresAt: Long? = null,
        cardCreatedAt: Long = 0L,
    ): ChatMessage = ChatMessages.card(
        id = id,
        sessionId = "s1",
        payload = ActionCardPayload(
            kind = kind,
            state = state,
            title = id,
            actions = actions,
            createdAt = cardCreatedAt,
            expiresAt = expiresAt,
        ),
        createdAt = createdAt,
    )

    private fun text(id: String, createdAt: Long): ChatMessage = ChatMessages.text(
        id = id,
        sessionId = "s1",
        role = MessageRole.USER,
        text = "随便聊聊",
        createdAt = createdAt,
    )

    @Test
    fun messageTimeIsNotEnoughActivePendingDot() {
        val messages = listOf(
            message("live", now - 1_000, ActionCardKind.CALENDAR_WRITE, ActionCardState.PENDING, expiresAt = now + 1_000),
            message("stale", now - 2_000, ActionCardKind.CALENDAR_WRITE, ActionCardState.PENDING, expiresAt = now - 1),
            text("plain", now),
        )

        val sections = ActionCardBoard.sectioned(messages, now)

        assertEquals(listOf("live"), sections.pending.map { it.message.id }, "过期的待确认卡不该还算待办")
        assertEquals(listOf("stale"), sections.history.map { it.message.id })
        assertEquals(1, ActionCardBoard.pendingCount(messages, now))
    }

    @Test
    fun timerWithCancelButtonIsRunningNotHistory() {
        val messages = listOf(
            message("timer", now, ActionCardKind.TIMER, ActionCardState.SUCCESS, listOf(CardAction.CANCEL_TIMER)),
        )

        val sections = ActionCardBoard.sectioned(messages, now)

        assertTrue(sections.pending.isEmpty())
        assertEquals(listOf("timer"), sections.running.map { it.message.id })
        assertTrue(sections.history.isEmpty(), "还挂着取消键的倒计时不该混进记录里")
    }

    @Test
    fun firedTimerBecomesHistory() {
        val messages = listOf(
            message("fired", now, ActionCardKind.TIMER, ActionCardState.SUCCESS, actions = emptyList()),
        )

        val sections = ActionCardBoard.sectioned(messages, now)

        assertEquals(listOf("fired"), sections.history.map { it.message.id })
        assertEquals(0, ActionCardBoard.pendingCount(messages, now))
    }

    @Test
    fun sectionsKeepNewestFirstAndPreferCardTime() {
        val messages = listOf(
            // 消息是旧的，但卡片在确认后更新过——排序应当信卡片时间。
            message(
                id = "updated",
                createdAt = now - 10_000,
                kind = ActionCardKind.CALENDAR_WRITE,
                state = ActionCardState.SUCCESS,
                cardCreatedAt = now,
            ),
            message("older", now - 5_000, ActionCardKind.GOAL_DONE, ActionCardState.SUCCESS),
        )

        val history = ActionCardBoard.sectioned(messages, now).history

        assertEquals(listOf("updated", "older"), history.map { it.message.id })
    }

    @Test
    fun plainMessagesAreIgnored() {
        val sections = ActionCardBoard.sectioned(listOf(text("a", now), text("b", now - 1)), now)
        assertTrue(sections.isEmpty)
        assertEquals(0, sections.total)
    }

    @Test
    fun overduePendingCardRendersAsExpired() {
        val live = ActionCardPayload(
            kind = ActionCardKind.CALENDAR_WRITE,
            state = ActionCardState.PENDING,
            title = "要写进日历吗？",
            actions = listOf(CardAction.CONFIRM, CardAction.CANCEL),
            expiresAt = now + 1,
        )
        assertEquals(live, live.expiredIfDue(now))

        val settled = live.copy(expiresAt = now - 1).expiredIfDue(now)
        assertEquals(ActionCardState.EXPIRED, settled.state)
        assertEquals("这张卡过期了", settled.title)
        assertTrue(settled.actions.isEmpty(), "过期的卡不该还留着点不动的按钮")
        assertNull(settled.failureReason)
    }
}
