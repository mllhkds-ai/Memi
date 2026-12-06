package com.memi.agent

import com.memi.agent.card.ActionCardFactory
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActionCardFactoryTest {

    private val now = 1_000L
    private val draft = CalendarEventDraft(
        title = "牙医",
        startMillis = now + 60_000,
        endMillis = now + 3_600_000,
        timezone = "Asia/Shanghai",
    )

    @Test
    fun timerSuccessCarriesCancelHandle() {
        val card = ActionCardFactory.timer(
            ToolExecution(
                success = true,
                message = "25 分钟后提醒你喝水",
                kind = ToolKind.TIMER,
                data = ToolData.Timer(
                    triggerAt = now + 1_500_000,
                    notificationId = 42,
                    minutes = 25,
                    label = "喝水",
                ),
            ),
            now,
        )

        assertEquals(ActionCardKind.TIMER, card.kind)
        assertEquals(ActionCardState.SUCCESS, card.state)
        assertEquals("我盯着时间，到点叫你", card.title)
        assertEquals("42", card.refId)
        assertTrue(card.actions.contains(CardAction.CANCEL_TIMER))
        assertEquals("喝水", card.subject)
        assertEquals("还有 25 分钟", card.countdownText)
        assertEquals(now + 1_500_000, card.triggerAt)
    }

    /** 卡片跨过午夜后，时间和倒计时都要按"现在"重算，不能停在创建时的快照。 */
    @Test
    fun timerCardTextFollowsTheClockAcrossMidnight() {
        val zone = TimeZone.of("Asia/Shanghai")
        val triggerAt = Instant.parse("2026-12-06T17:00:00Z").toEpochMilliseconds() // 12/7 01:00
        val beforeMidnight = Instant.parse("2026-12-06T15:50:00Z").toEpochMilliseconds() // 12/6 23:50
        val afterMidnight = Instant.parse("2026-12-06T16:50:00Z").toEpochMilliseconds() // 12/7 00:50

        assertEquals("明天 01:00", ActionCardFactory.timerTimeText(triggerAt, beforeMidnight, zone))
        assertEquals("还有 1 小时 10 分钟", ActionCardFactory.timerCountdownText(triggerAt, beforeMidnight))
        assertEquals("今天 01:00", ActionCardFactory.timerTimeText(triggerAt, afterMidnight, zone))
        assertEquals("还有 10 分钟", ActionCardFactory.timerCountdownText(triggerAt, afterMidnight))
        assertNull(ActionCardFactory.timerCountdownText(triggerAt, triggerAt + 1))
    }

    @Test
    fun timerFailureExplainsNextStep() {
        val card = ActionCardFactory.timer(
            ToolExecution(false, "还没有通知权限", ToolKind.TIMER),
            now,
        )

        assertEquals(ActionCardState.FAILED, card.state)
        assertEquals("提醒没设上", card.title)
        assertEquals("还没有通知权限", card.failureReason)
        assertTrue(card.nextStep!!.contains("通知"))
        assertTrue(card.actions.isEmpty())
    }

    @Test
    fun calendarPendingHasConfirmAndCancel() {
        val card = ActionCardFactory.calendarPending(draft, now)

        assertEquals(ActionCardState.PENDING, card.state)
        assertEquals("要写进日历吗？", card.title)
        assertEquals(listOf(CardAction.CONFIRM, CardAction.CANCEL), card.actions)
        assertEquals(now + ActionCardFactory.PENDING_TTL_MS, card.expiresAt)
    }

    @Test
    fun calendarSuccessOffersViewWhenEventIdExists() {
        val card = ActionCardFactory.calendarWrite(
            ToolExecution(
                success = true,
                message = "已写入日历：牙医",
                kind = ToolKind.CALENDAR_WRITE,
                data = ToolData.CalendarEvent(
                    eventId = 7,
                    title = "牙医",
                    startMillis = draft.startMillis,
                    endMillis = draft.endMillis,
                ),
            ),
            draft,
            now,
        )

        assertEquals(ActionCardState.SUCCESS, card.state)
        assertEquals("写进日历了", card.title)
        assertEquals("7", card.refId)
        assertEquals(listOf(CardAction.VIEW_CALENDAR), card.actions)
    }

    @Test
    fun calendarSuccessWithoutEventIdHidesView() {
        val card = ActionCardFactory.calendarWrite(
            ToolExecution(true, "已写入日历：牙医", ToolKind.CALENDAR_WRITE),
            draft,
            now,
        )

        assertTrue(card.actions.isEmpty())
        assertNull(card.refId)
    }

    @Test
    fun calendarFailureKeepsTheReason() {
        val card = ActionCardFactory.calendarWrite(
            ToolExecution(false, "还没有日历写入权限", ToolKind.CALENDAR_WRITE),
            draft,
            now,
        )

        assertEquals(ActionCardState.FAILED, card.state)
        assertEquals("这次没写进去", card.title)
        assertEquals("还没有日历写入权限", card.failureReason)
        assertTrue(card.nextStep!!.contains("日历"))
        // 草稿还在卡片里，所以能直接重试；没有参数的失败（比如倒计时）不给这个按钮。
        assertEquals(listOf(CardAction.RETRY), card.actions)
        assertNotNull(card.draft)
    }

    @Test
    fun calendarFailurePrefersExecutorNextStep() {
        // "没有可写入的日历"和"没有权限"是两件事，下一步动作也不一样，
        // 所以下一步由执行器给，卡片只负责照抄。
        val card = ActionCardFactory.calendarWrite(
            ToolExecution(
                success = false,
                message = "这台设备还没有可写入的日历",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "在打开的日历界面里点保存",
            ),
            draft,
            now,
        )

        assertEquals("在打开的日历界面里点保存", card.nextStep)
    }

    @Test
    fun timerFailurePrefersExecutorNextStep() {
        val card = ActionCardFactory.timer(
            ToolExecution(
                success = false,
                message = "还没有通知权限",
                kind = ToolKind.TIMER,
                nextStep = "去设置里允许通知",
            ),
            now,
        )

        assertEquals(ActionCardState.FAILED, card.state)
        assertEquals("去设置里允许通知", card.nextStep)
    }

    @Test
    fun timerCardShowsSubjectTimeAndCountdown() {
        val card = ActionCardFactory.timer(
            ToolExecution(
                success = true,
                message = "25 分钟后提醒你喝水",
                kind = ToolKind.TIMER,
                data = ToolData.Timer(
                    triggerAt = now + 25 * 60_000L,
                    notificationId = 7,
                    minutes = 25,
                    label = "喝水",
                ),
            ),
            now,
        )

        // 事项 > 时间 > 状态：事项单独拎出来，时间落到具体钟点，
        // 倒计时说"还有 25 分钟"，避免被读成"这件事要持续 25 分钟"。
        assertEquals("喝水", card.subject)
        assertNotNull(card.timeText)
        assertTrue(card.timeText!!.contains(":"), "时间要落到具体钟点：${card.timeText}")
        assertEquals("还有 25 分钟", card.countdownText)
        assertTrue(card.fields.isEmpty(), "新卡片不再用表单式字段")
    }

    @Test
    fun longTimerDropsTheCountdown() {
        val card = ActionCardFactory.timer(
            ToolExecution(
                success = true,
                message = "明天 07:00 提醒你",
                kind = ToolKind.TIMER,
                data = ToolData.Timer(
                    triggerAt = now + 14 * 60 * 60_000L,
                    notificationId = 8,
                    minutes = 14 * 60,
                    label = null,
                ),
            ),
            now,
        )

        assertNotNull(card.timeText)
        assertNull(card.countdownText, "跨半天的事再写「还有 14 小时」只是噪音")
        assertEquals("到点提醒", card.subject, "没给事项时给一个中性说法，不留空")
    }

    @Test
    fun calendarCardCarriesSubjectAndTime() {
        val card = ActionCardFactory.calendarPending(draft, now)

        assertEquals("牙医", card.subject)
        assertNotNull(card.timeText)
        assertNull(card.countdownText)
        assertEquals(listOf(CardAction.CONFIRM, CardAction.CANCEL), card.actions)
    }

    @Test
    fun goalDoneUsesMimiVoice() {
        val card = ActionCardFactory.goalDone("交房租", success = true, now = now)

        assertEquals(ActionCardKind.GOAL_DONE, card.kind)
        assertEquals(ActionCardState.SUCCESS, card.state)
        assertEquals("这件事算完成了", card.title)
        assertEquals("交房租", card.subject)
        assertNull(card.timeText, "约定没有具体时刻，就别硬造一个")
    }
}
