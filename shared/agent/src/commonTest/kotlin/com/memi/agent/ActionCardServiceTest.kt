package com.memi.agent

import com.memi.agent.card.ActionCardFactory
import com.memi.agent.card.ActionCardService
import com.memi.domain.agent.AgentEvent
import com.memi.domain.agent.AgentFacade
import com.memi.domain.agent.ConsolidationOutcome
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.MessageProjection
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.TimerRepository
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 卡片状态机。
 *
 * 这套逻辑以前长在 ChatViewModel 里，"确认写入 / 取消 / 过期 / 响铃对账"混在 UI 状态中，
 * 测不到也不该在 UI 层。抽出来之后这里把每条分支钉住——尤其是失败与过期：
 * 它们最容易在改文案时被顺手改坏。
 */
class ActionCardServiceTest {

    private val now = 1_700_000_000_000L
    private val time = FakeTime(now)
    private val draft = CalendarEventDraft(
        title = "牙医",
        startMillis = now + 3_600_000,
        endMillis = now + 7_200_000,
        timezone = "Asia/Shanghai",
    )

    private suspend fun pendingCalendarCard(conversations: FakeConversationRepository): String {
        val session = conversations.createSession("新的对话", now)
        val message = ChatMessages.card(
            id = "card-1",
            sessionId = session.id,
            payload = ActionCardFactory.calendarPending(draft, now),
            createdAt = now,
        )
        conversations.appendMessage(message)
        return message.id
    }

    private suspend fun timerCard(
        conversations: FakeConversationRepository,
        sessionId: String,
        notificationId: Int = 7,
    ): String {
        val message = ChatMessages.card(
            id = "card-timer",
            sessionId = sessionId,
            payload = ActionCardFactory.timer(
                ToolExecution(
                    success = true,
                    message = "25 分钟后提醒你喝水",
                    kind = ToolKind.TIMER,
                    data = com.memi.domain.tool.ToolData.Timer(
                        triggerAt = now + 25 * 60_000,
                        notificationId = notificationId,
                        minutes = 25,
                        label = "喝水",
                    ),
                ),
                now,
            ),
            createdAt = now,
        )
        conversations.appendMessage(message)
        return message.id
    }

    @Test
    fun confirmWritesThroughAndRecordsTheCardState() = runTest {
        val conversations = FakeConversationRepository()
        val audit = FakeAgentAuditRepository()
        val facade = FakeFacade()
        val id = pendingCalendarCard(conversations)
        val service = ActionCardService(conversations, facade, null, audit, time)

        val result = service.confirmCalendar(id)

        assertTrue(result.success)
        assertNull(result.message)
        val payload = MessageProjection.actionCard(conversations.messages.first { it.id == id })!!
        assertEquals(ActionCardState.SUCCESS, payload.state)
        assertEquals("写进日历了", payload.title)
        assertTrue(
            audit.recorded.any {
                it.type == AgentAuditType.CARD_STATE && it.detail == "calendar_write:confirm" && it.success
            },
            "卡片状态要留审计，才能查'这张卡为什么没写进去'",
        )
    }

    @Test
    fun failedWriteKeepsTheDraftForRetry() = runTest {
        val conversations = FakeConversationRepository()
        val facade = FakeFacade(
            confirmResult = ToolExecution(false, "没有日历权限", ToolKind.CALENDAR_WRITE),
        )
        val id = pendingCalendarCard(conversations)
        val service = ActionCardService(conversations, facade, null, FakeAgentAuditRepository(), time)

        val result = service.confirmCalendar(id)

        assertFalse(result.success)
        assertEquals("没有日历权限", result.message)
        val payload = MessageProjection.actionCard(conversations.messages.first { it.id == id })!!
        assertEquals(ActionCardState.FAILED, payload.state)
        assertEquals(listOf(CardAction.RETRY), payload.actions)
        assertEquals(draft, payload.draft, "草稿不能丢，否则「再试一次」没东西可写")
    }

    @Test
    fun cancellingAFiredTimerMustNotClaimSuccess() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("新的对话", now)
        val id = timerCard(conversations, session.id, notificationId = 7)
        // 闹钟记录已经没了 = 响过了
        val timers = FakeTimerRepository()
        val service = ActionCardService(conversations, FakeFacade(), timers, FakeAgentAuditRepository(), time)

        assertFalse(service.cancelTimer(id))

        val payload = MessageProjection.actionCard(conversations.messages.first { it.id == id })!!
        assertEquals("时间到了，我叫过你了", payload.title)
        assertTrue(payload.actions.isEmpty(), "已经发生过的事不能再留着取消键")
    }

    @Test
    fun cancellingALiveTimerUpdatesTheCard() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("新的对话", now)
        val id = timerCard(conversations, session.id, notificationId = 7)
        val timers = FakeTimerRepository().apply {
            save(PendingTimer(7, now + 25 * 60_000, 25, "喝水", now))
        }
        val facade = FakeFacade(cancelTimerResult = true)
        val service = ActionCardService(conversations, facade, timers, FakeAgentAuditRepository(), time)

        assertTrue(service.cancelTimer(id))

        val payload = MessageProjection.actionCard(conversations.messages.first { it.id == id })!!
        assertEquals(ActionCardState.CANCELLED, payload.state)
        assertEquals("好，撤掉了", payload.title)
    }

    @Test
    fun expireDueSettlesOnlyOverduePendingCards() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("新的对话", now)
        conversations.appendMessage(
            ChatMessages.card(
                id = "live",
                sessionId = session.id,
                payload = ActionCardFactory.calendarPending(draft, now),
                createdAt = now,
            ),
        )
        // 把时间推到 TTL 之后
        val later = now + 25 * 60 * 60 * 1000
        val service = ActionCardService(
            conversations,
            FakeFacade(),
            null,
            FakeAgentAuditRepository(),
            FakeTime(later),
        )

        assertEquals(1, service.expireDue(session.id))

        val payload = MessageProjection.actionCard(conversations.messages.first { it.id == "live" })!!
        assertEquals(ActionCardState.EXPIRED, payload.state)
        assertTrue(payload.actions.isEmpty())
        // 幂等：再跑一次没有新变化
        assertEquals(0, service.expireDue(session.id))
    }

    @Test
    fun latestPendingAndArmedTimerQueries() = runTest {
        val conversations = FakeConversationRepository()
        val cardId = pendingCalendarCard(conversations)
        val timers = FakeTimerRepository().apply {
            save(PendingTimer(7, now + 25 * 60_000, 25, "喝水", now))
        }
        val service = ActionCardService(
            conversations,
            FakeFacade(),
            timers,
            FakeAgentAuditRepository(),
            time,
        )
        val sessionId = conversations.sessions.first().id

        assertEquals(cardId, service.latestPending(sessionId)?.id)
        assertFalse(service.hasArmedTimers(sessionId), "待确认的日程卡不是倒计时")

        timerCard(conversations, sessionId, notificationId = 7)
        assertTrue(service.hasArmedTimers(sessionId))
    }

    private class FakeFacade(
        var confirmResult: ToolExecution = ToolExecution(true, "已写入日历", ToolKind.CALENDAR_WRITE),
        var cancelTimerResult: Boolean = true,
    ) : AgentFacade {
        override fun respond(
            sessionId: String,
            userText: String,
            image: com.memi.domain.model.OutgoingImage?,
        ): Flow<AgentEvent> = emptyFlow()

        override suspend fun consolidate(sessionId: String) =
            ConsolidationOutcome(createdMemories = 0, summarizedMessages = 0, summary = null)

        override suspend fun confirmCalendarEvent(
            sessionId: String,
            draft: CalendarEventDraft,
        ): ToolExecution = confirmResult

        override suspend fun cancelCalendarEvent(sessionId: String, draft: CalendarEventDraft) = Unit

        override suspend fun cancelTimer(notificationId: Int): Boolean = cancelTimerResult
    }

    private class FakeTimerRepository : TimerRepository {
        private val items = mutableMapOf<Int, PendingTimer>()

        override suspend fun save(timer: PendingTimer) {
            items[timer.notificationId] = timer
        }

        override suspend fun remove(notificationId: Int) {
            items.remove(notificationId)
        }

        override suspend fun all(): List<PendingTimer> = items.values.toList()

        override suspend fun byNotificationId(notificationId: Int): PendingTimer? = items[notificationId]

        override suspend fun due(nowMillis: Long): List<PendingTimer> =
            items.values.filter { it.triggerAt <= nowMillis }
    }
}
