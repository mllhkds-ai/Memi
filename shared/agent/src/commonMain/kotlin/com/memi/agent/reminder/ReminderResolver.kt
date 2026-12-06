package com.memi.agent.reminder

import com.memi.agent.planning.CalendarWriteIntentParser
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * 提醒的唯一裁决层：确定性、可单测、不调模型。
 *
 * 规则只有一句：**能唯一落到未来某一刻才排，否则问。**
 * - 时长（「10分钟后」）直接算；
 * - 日期/时段都明确（「明天早上7点」）直接算；
 * - 只有 12 小时制钟点（「一点」「八点」）→ 两个候选，问；
 * - 说了「今天下午3点」但已经过了 → 不偷偷滚到明天，问要不要改；
 * - 超过期限/已经过去 → 明确拒绝，不排。
 */
object ReminderResolver {

    fun resolve(
        draft: ReminderDraft,
        nowMillis: Long,
        zone: TimeZone,
    ): ReminderResolution {
        draft.durationMinutes?.let { minutes ->
            if (minutes !in 1..MAX_DURATION_MINUTES) {
                return ReminderResolution.Reject("这个时长我排不了，换一个短一点的？")
            }
            return ReminderResolution.Arm(nowMillis + minutes * 60_000L, draft.label)
        }

        if (draft.needsExplicitDate) {
            val quoted = draft.timeText
                ?.takeIf { it.isNotBlank() }
                ?.let { "「$it」" }
                ?: "这个日期"
            return ReminderResolution.Ask(
                draft = draft,
                candidates = emptyList(),
                // 原句后面还挂着「说成「周五下午三点」这样我就记得住」，是一条使用说明。
                // 固定文案一轮里出现几次，就成了最好认的机器味；问一句就够。
                question = "${quoted}是几号？",
            )
        }

        val hour = draft.hour
            ?: return ReminderResolution.Ask(
                draft = draft,
                candidates = emptyList(),
                question = when {
                    draft.label.isNullOrBlank() -> "要几点提醒你？"
                    else -> "${draft.label}要几点提醒你？"
                },
            )

        val candidateSet = candidates(draft, hour, nowMillis, zone)
        val distinct = candidateSet.values
            .distinct()
            .filter { it > nowMillis + MIN_LEAD_MS && it <= nowMillis + MAX_HORIZON_MS }
            .sorted()

        return when {
            distinct.isEmpty() -> ReminderResolution.Reject("这个时间已经过了，换个时间吧。")
            distinct.size == 1 && !candidateSet.needsConfirmation ->
                ReminderResolution.Arm(distinct.first(), draft.label)
            else -> {
                val candidates = distinct.take(MAX_CANDIDATES).map { triggerAt ->
                    ReminderCandidate(triggerAt, spoken(triggerAt, nowMillis, zone))
                }
                ReminderResolution.Ask(
                    draft = draft,
                    candidates = candidates,
                    question = questionFor(draft, candidates),
                )
            }
        }
    }

    private data class CandidateSet(
        val values: List<Long>,
        /** 明确说了「今天」但已经过了：就算只剩一个候选，也要先问，不能自动改到明天。 */
        val needsConfirmation: Boolean = false,
    )

    private fun candidates(
        draft: ReminderDraft,
        hour: Int,
        nowMillis: Long,
        zone: TimeZone,
    ): CandidateSet {
        val minute = draft.minute.coerceIn(0, 59)
        val readings = readings(draft.period, hour)
        val today = localDate(nowMillis, zone)
        val explicitDate = draft.date?.let { date ->
            val offsetDays = when (date) {
                ReminderDate.TODAY -> 0
                ReminderDate.TOMORROW -> 1
                ReminderDate.DAY_AFTER -> 2
            }
            today.plus(offsetDays, DateTimeUnit.DAY)
        }

        if (explicitDate != null) {
            val onDate = readings.map { at(explicitDate, it, minute, zone) }
            val future = onDate.filter { it > nowMillis + MIN_LEAD_MS }
            if (future.isNotEmpty()) return CandidateSet(future)
            // 明确说了「今天」但这个点已经过了：不自动滚，拿明天的同一钟点去问。
            return CandidateSet(
                values = readings.map { at(explicitDate.plus(1, DateTimeUnit.DAY), it, minute, zone) },
                needsConfirmation = true,
            )
        }

        return CandidateSet(
            values = readings.flatMap { reading ->
                val todayAt = at(today, reading, minute, zone)
                if (todayAt > nowMillis + MIN_LEAD_MS) {
                    listOf(todayAt)
                } else {
                    listOf(at(today.plus(1, DateTimeUnit.DAY), reading, minute, zone))
                }
            },
        )
    }

    /** 时段明确就只按 24 小时制算；没时段就是两个读数，不替用户选。 */
    private fun readings(period: ReminderPeriod?, hour: Int): List<Int> = when (period) {
        ReminderPeriod.EARLY_MORNING -> listOf(if (hour == 12) 0 else hour)
        // 「上午十二点」按中午算；「凌晨十二点」才是 0 点。
        ReminderPeriod.MORNING -> listOf(if (hour == 12) 12 else hour)
        ReminderPeriod.NOON,
        ReminderPeriod.AFTERNOON,
        -> listOf(if (hour in 1..11) hour + 12 else hour)
        ReminderPeriod.EVENING,
        ReminderPeriod.NIGHT,
        -> listOf(
            when {
                hour in 1..11 -> hour + 12
                hour == 12 -> 0
                else -> hour
            },
        )
        null -> when {
            hour in 1..11 -> listOf(hour, hour + 12)
            hour == 12 -> listOf(0, 12)
            else -> listOf(hour)
        }
    }

    private fun at(date: LocalDate, hour: Int, minute: Int, zone: TimeZone): Long =
        LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()

    private fun localDate(nowMillis: Long, zone: TimeZone) =
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date

    private fun questionFor(
        draft: ReminderDraft,
        candidates: List<ReminderCandidate>,
    ): String {
        val quoted = draft.timeText
            ?.takeIf { it.isNotBlank() }
            ?.let { "「$it」" }
            ?: "这个时间"
        // 问句会原样出现在聊天里，所以只要够短、够像人话：
        // 原来那句「……是明天上午 10 点（明天 10:00），还是明天晚上 10 点（明天 22:00）？你说一声，我按你的来。」
        // 盲审三票全判不合格（像系统提示音）。这里只留「下午 1 点 / 凌晨 1 点」这种口语读法。
        fun short(text: String): String = text
            .substringBefore("（")
            .removePrefix("今天")
            .removePrefix("明天")
            .removePrefix("后天")
            .trim()
        return when (candidates.size) {
            1 -> "${quoted}已经过了，改成${short(candidates[0].text)}？"
            else -> "${quoted}是${short(candidates[0].text)}，还是${short(candidates[1].text)}？"
        }
    }

    /** 给问句用的口语时间：「今天下午 1 点（13:00）」，比裸 24 小时更像人话。 */
    private fun spoken(triggerAt: Long, nowMillis: Long, zone: TimeZone): String {
        val target = Instant.fromEpochMilliseconds(triggerAt).toLocalDateTime(zone)
        val today = localDate(nowMillis, zone)
        val day = when (target.date) {
            today -> "今天"
            today.plus(1, DateTimeUnit.DAY) -> "明天"
            today.plus(2, DateTimeUnit.DAY) -> "后天"
            else -> "${target.month.number} 月 ${target.day} 日"
        }
        val period = when (target.hour) {
            in 0..5 -> "凌晨"
            in 6..11 -> "上午"
            12 -> "中午"
            in 13..17 -> "下午"
            else -> "晚上"
        }
        val hour12 = if (target.hour % 12 == 0) 12 else target.hour % 12
        val minute = if (target.minute == 0) "" else " ${target.minute} 分"
        val clock = CalendarWriteIntentParser.formatClockTime(triggerAt, nowMillis, zone)
        return "$day$period $hour12 点$minute（$clock）"
    }

    private const val MIN_LEAD_MS = 30_000L
    private const val MAX_DURATION_MINUTES = 240
    private const val MAX_HORIZON_MS = 3L * 24 * 60 * 60 * 1000
    private const val MAX_CANDIDATES = 2
}
