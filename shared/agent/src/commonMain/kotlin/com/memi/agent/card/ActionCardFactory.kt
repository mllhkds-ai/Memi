package com.memi.agent.card

import com.memi.agent.planning.CalendarWriteIntentParser
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import kotlinx.datetime.TimeZone

/**
 * 工具结果 → 卡片。文案口径见开发计划 10.1：标题是米米说话，字段是事实，按钮是动作。
 *
 * 卡片不负责执行，只负责把「发生了什么、还能做什么」说清楚。
 *
 * 正文按**事项 > 时间 > 状态**组织：事项单独放大，时间与倒计时并进一行，
 * 状态由 `state` 推导（UI 层渲染），不再塞进"标签: 值"的表单里。
 */
object ActionCardFactory {

    /** 待确认卡 24 小时没人理就过期，避免重启后留下幽灵待办。 */
    const val PENDING_TTL_MS = 24L * 60 * 60 * 1000

    fun timer(outcome: ToolExecution, now: Long): ActionCardPayload {
        val data = outcome.data as? ToolData.Timer
        return if (outcome.success) {
            ActionCardPayload(
                kind = ActionCardKind.TIMER,
                state = ActionCardState.SUCCESS,
                title = "我盯着时间，到点叫你",
                subject = data?.label?.takeIf { it.isNotBlank() } ?: "到点提醒",
                timeText = data?.let { timerTimeText(it.triggerAt, now) },
                // 「还有 25 分钟」而不是「时长 25 分钟」：后者容易被读成这件事要持续多久。
                // 跨半天的事不写倒计时，"还有 14 小时"既不直观也没有信息量。
                countdownText = data?.let { timerCountdownText(it.triggerAt, now) },
                triggerAt = data?.triggerAt,
                actions = if (data != null) listOf(CardAction.CANCEL_TIMER) else emptyList(),
                refId = data?.notificationId?.toString(),
                createdAt = now,
            )
        } else {
            ActionCardPayload(
                kind = ActionCardKind.TIMER,
                state = ActionCardState.FAILED,
                title = "提醒没设上",
                failureReason = outcome.message,
                nextStep = outcome.nextStep ?: "去设置里允许通知，再跟我说一次",
                createdAt = now,
            )
        }
    }

    /** 按"现在"重算提醒的钟点；跨天时「明天 01:00」会正确变成「今天 01:00」。 */
    fun timerTimeText(triggerAt: Long, now: Long): String =
        timerTimeText(triggerAt, now, TimeZone.currentSystemDefault())

    /** 带时区的重载，给测试和跨时区场景用。 */
    fun timerTimeText(triggerAt: Long, now: Long, zone: TimeZone): String =
        CalendarWriteIntentParser.formatClockTime(triggerAt, now, zone)

    /**
     * 按"现在"重算倒计时；超过 6 小时或已经到点就不写。
     *
     * 存下来的 `countdownText` 只是创建时的快照，卡片一直开着时不能拿它当实时值。
     */
    fun timerCountdownText(triggerAt: Long, now: Long): String? {
        val remaining = triggerAt - now
        if (remaining <= 0L) return null
        val minutes = ((remaining + 59_999L) / 60_000L).toInt()
        if (minutes > SIX_HOURS) return null
        return "还有 ${durationText(minutes)}"
    }

    fun calendarPending(draft: CalendarEventDraft, now: Long): ActionCardPayload =
        ActionCardPayload(
            kind = ActionCardKind.CALENDAR_WRITE,
            state = ActionCardState.PENDING,
            title = "要写进日历吗？",
            subject = draft.title,
            timeText = CalendarWriteIntentParser.formatDraftTime(draft, now),
            actions = listOf(CardAction.CONFIRM, CardAction.CANCEL),
            draft = draft,
            createdAt = now,
            expiresAt = now + PENDING_TTL_MS,
        )

    fun calendarWrite(
        outcome: ToolExecution,
        draft: CalendarEventDraft,
        now: Long,
    ): ActionCardPayload {
        val data = outcome.data as? ToolData.CalendarEvent
        val eventId = data?.eventId?.takeIf { it > 0 }
        return if (outcome.success) {
            ActionCardPayload(
                kind = ActionCardKind.CALENDAR_WRITE,
                state = ActionCardState.SUCCESS,
                title = "写进日历了",
                subject = draft.title,
                timeText = CalendarWriteIntentParser.formatDraftTime(draft, now),
                actions = if (eventId != null) listOf(CardAction.VIEW_CALENDAR) else emptyList(),
                refId = eventId?.toString(),
                createdAt = now,
            )
        } else {
            ActionCardPayload(
                kind = ActionCardKind.CALENDAR_WRITE,
                state = ActionCardState.FAILED,
                title = "这次没写进去",
                subject = draft.title,
                timeText = CalendarWriteIntentParser.formatDraftTime(draft, now),
                // 草稿还在卡片里，失败可以直接重来一次：补完权限、改完时间再点一下就行，
                // 不用把刚才那句话再说一遍。
                actions = listOf(CardAction.RETRY),
                failureReason = outcome.message,
                nextStep = outcome.nextStep ?: "去设置里允许写日历，再试一次",
                draft = draft,
                createdAt = now,
            )
        }
    }

    fun calendarCancelled(draft: CalendarEventDraft, now: Long): ActionCardPayload =
        ActionCardPayload(
            kind = ActionCardKind.CALENDAR_WRITE,
            state = ActionCardState.CANCELLED,
            title = "好，先不写",
            subject = draft.title,
            timeText = CalendarWriteIntentParser.formatDraftTime(draft, now),
            createdAt = now,
        )

    fun goalDone(title: String?, success: Boolean, now: Long): ActionCardPayload =
        if (success) {
            ActionCardPayload(
                kind = ActionCardKind.GOAL_DONE,
                state = ActionCardState.SUCCESS,
                title = "这件事算完成了",
                subject = title?.takeIf { it.isNotBlank() },
                createdAt = now,
            )
        } else {
            ActionCardPayload(
                kind = ActionCardKind.GOAL_DONE,
                state = ActionCardState.FAILED,
                title = "没标上，等下再试",
                subject = title?.takeIf { it.isNotBlank() },
                // 这里没有可重放的参数（目标 id 不在这张卡上），
                // 所以不能写"再点一次"——用户会去找一个不存在的按钮。
                nextStep = "过一会儿跟我说一声「那个做完了」就行",
                createdAt = now,
            )
        }

    private fun durationText(minutes: Int): String = when {
        minutes >= 60 && minutes % 60 != 0 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        minutes >= 60 -> "${minutes / 60} 小时"
        else -> "$minutes 分钟"
    }

    private const val SIX_HOURS = 6 * 60
}
