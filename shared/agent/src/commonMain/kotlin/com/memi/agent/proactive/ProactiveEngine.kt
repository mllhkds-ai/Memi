package com.memi.agent.proactive

import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.model.Goal
import com.memi.domain.model.Ids
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.ProactiveLevel
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.tool.AssistantToolExecutor

/** 一次主动扫描的产出。 */
data class ProactiveScanResult(
    val created: Int = 0,
    val skipped: Int = 0,
)

/**
 * 主动性引擎（首个场景：日程临近提醒）。
 *
 * 设计要点：
 * - 差距来源：日程开始时间与「现在」的差值，落入提醒窗口即产生机会；
 * - 分级：日程提醒只到 SUGGEST，不触碰系统写入，符合失败代价映射；
 * - 去重：dedupeKey = 事件 id + 窗口，周期扫描不会重复打扰；
 * - 机械执行：引擎只生成建议，是否展示/行动由 UI 与用户决定。
 */
class ProactiveEngine(
    private val toolExecutor: AssistantToolExecutor?,
    private val proactiveRepository: ProactiveRepository,
    private val time: TimeProvider,
    private val lookaheadMinutes: Int = DEFAULT_LOOKAHEAD,
    private val leadMinutes: Int = DEFAULT_LEAD,
    private val goalRepository: GoalRepository? = null,
    private val goalLeadMinutes: Int = DEFAULT_GOAL_LEAD,
) {
    suspend fun scanCalendar(): ProactiveScanResult {
        val executor = toolExecutor ?: return ProactiveScanResult()
        val now = time.nowMillis()
        val events = runCatching {
            executor.upcomingEvents(now, now + lookaheadMinutes * 60_000L)
        }.getOrDefault(emptyList())

        var created = 0
        var skipped = 0
        for (event in events) {
            val minutes = event.minutesUntilStart
            if (minutes < 0 || minutes > leadMinutes) continue

            val dedupeKey = "cal:${event.eventId}:${leadMinutes}"
            if (proactiveRepository.existsByDedupeKey(dedupeKey)) {
                skipped++
                continue
            }

            val level = ProactiveLevel.SUGGEST
            val title = if (minutes <= 5) "马上要开始了" else "快到时间了"
            val body = buildBody(event, minutes)
            proactiveRepository.insert(
                ProactiveSuggestion(
                    id = Ids.newId("pro"),
                    kind = ProactiveKind.CALENDAR_UPCOMING,
                    level = level,
                    title = title,
                    body = body,
                    createdAt = now,
                    triggerAt = now,
                    eventStartAt = event.startAt,
                    relatedId = event.eventId,
                    dedupeKey = dedupeKey,
                ).let { require(it.level.ordinal <= it.maxLevel.ordinal) { "主动等级越权" }; it },
            )
            created++
        }
        return ProactiveScanResult(created, skipped)
    }

    /**
     * 扫描跟进中的承诺/目标：临近与逾期各提醒一次。
     * 等级固定为 REMIND，只提醒、不代用户宣称已完成。
     */
    suspend fun scanGoals(): ProactiveScanResult {
        val goals = goalRepository ?: return ProactiveScanResult()
        val now = time.nowMillis()
        var created = 0
        var skipped = 0
        for (goal in goals.open()) {
            val minutes = goal.minutesUntilDue(now) ?: continue
            val state = when {
                minutes in 0..goalLeadMinutes -> GoalReminderState.DUE
                minutes < 0 && minutes >= -OVERDUE_WINDOW_MINUTES -> GoalReminderState.OVERDUE
                else -> continue
            }
            val dedupeKey = "goal:${goal.id}:${state.name.lowercase()}"
            if (proactiveRepository.existsByDedupeKey(dedupeKey)) {
                skipped++
                continue
            }
            proactiveRepository.insert(goalSuggestion(goal, state, minutes, now, dedupeKey))
            created++
        }
        return ProactiveScanResult(created, skipped)
    }

    private fun goalSuggestion(
        goal: Goal,
        state: GoalReminderState,
        minutes: Int,
        now: Long,
        dedupeKey: String,
    ): ProactiveSuggestion {
        val level = ProactiveLevel.REMIND
        val (title, body) = when (state) {
            GoalReminderState.DUE -> {
                val whenText = if (minutes <= 1) "快到了" else "还有 $minutes 分钟"
                "答应要做的事" to "你答应过「${goal.title}」，$whenText。做了的话记得告诉我。"
            }
            GoalReminderState.OVERDUE -> {
                val overdueText = formatOverdue(-minutes)
                "有件事还没跟进" to "你说过「${goal.title}」，已经过去 ${overdueText} 了。做完了吗，还是要改时间？"
            }
        }
        return ProactiveSuggestion(
            id = Ids.newId("pro"),
            kind = ProactiveKind.PROMISE_DUE,
            level = level,
            title = title,
            body = body,
            createdAt = now,
            triggerAt = now,
            eventStartAt = goal.dueAt,
            relatedId = goal.id,
            dedupeKey = dedupeKey,
        ).let { require(it.level.ordinal <= it.maxLevel.ordinal) { "主动等级越权" }; it }
    }

    private fun formatOverdue(minutes: Int): String {
        val hours = minutes / 60
        val days = hours / 24
        return when {
            days >= 1 -> "$days 天"
            hours >= 1 -> "$hours 小时"
            else -> "$minutes 分钟"
        }
    }

    private fun buildBody(event: CalendarUpcoming, minutes: Int): String = buildString {
        append("「${event.title}」")
        append(
            when {
                minutes <= 0 -> "现在就要开始了。"
                minutes == 1 -> "1 分钟后开始。"
                else -> "$minutes 分钟后开始。"
            },
        )
        if (!event.location.isNullOrBlank()) append("地点在${event.location}。")
        append("要不要我帮你看看之前的记录？")
    }

    private enum class GoalReminderState { DUE, OVERDUE }

    private companion object {
        const val DEFAULT_LOOKAHEAD = 120
        const val DEFAULT_LEAD = 30
        const val DEFAULT_GOAL_LEAD = 60
        const val OVERDUE_WINDOW_MINUTES = 7 * 24 * 60
    }
}
