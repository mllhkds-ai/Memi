package com.memi.agent.planning

import com.memi.domain.tool.CalendarRange
import kotlinx.datetime.number
import kotlinx.datetime.DateTimeUnit
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * Tier 2 日历查询的规则路由。P1 只读，不创建/修改日程。
 * 支持今天/明天/后天/本周/下周/本月，默认今天。
 */
object CalendarIntentParser {
    private val calendarWords = listOf(
        "日程", "安排", "会议", "日历", "有会",
        "schedule", "calendar", "agenda", "meeting",
    )
    private val queryMarkers = listOf(
        "有什么", "有哪些", "看看", "查", "有没有", "是什么", "什么安排",
        "吗", "?", "？", "what", "any", "show", "check",
    )
    private val createMarkers = listOf(
        "帮我约", "帮我安排", "给我安排", "添加日程", "新建日程", "创建日程",
        "加个日程", "加到日历", "添加到日历", "add to calendar", "create event",
        "schedule a", "book a",
    )
    private val dateWords = listOf(
        "今天", "明天", "后天", "这周", "本周", "下周", "下个星期", "本月", "这个月",
        "today", "tomorrow", "this week", "next week", "this month",
    )

    fun parse(raw: String, nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): CalendarRange? {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return null
        if (calendarWords.none { it in text }) return null
        if (createMarkers.any { it in text }) return null
        if (queryMarkers.none { it in text } && dateWords.none { it in text }) return null

        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        return when {
            containsAny(text, "明天", "tomorrow") -> dayRange(today.plus(1, DateTimeUnit.DAY), today, zone)
            containsAny(text, "后天", "day after tomorrow") -> dayRange(today.plus(2, DateTimeUnit.DAY), today, zone)
            containsAny(text, "这周", "本周", "this week") -> weekRange(today, 0, "本周", zone)
            containsAny(text, "下周", "下个星期", "next week") -> weekRange(today, 1, "下周", zone)
            containsAny(text, "本月", "这个月", "this month") -> monthRange(today, zone)
            else -> dayRange(today, today, zone)
        }
    }

    private fun dayRange(date: LocalDate, today: LocalDate, zone: TimeZone): CalendarRange {
        val label = when (date) {
            today -> "今天"
            today.plus(1, DateTimeUnit.DAY) -> "明天"
            today.plus(2, DateTimeUnit.DAY) -> "后天"
            else -> "${date.month.number} 月 ${date.day} 日"
        }
        return CalendarRange(
            startMillis = date.atStartOfDayIn(zone).toEpochMilliseconds(),
            endMillis = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds(),
            label = label,
        )
    }

    private fun weekRange(today: LocalDate, offsetWeeks: Int, label: String, zone: TimeZone): CalendarRange {
        val monday = today.minus(today.dayOfWeek.ordinal, DateTimeUnit.DAY)
            .plus(offsetWeeks * 7, DateTimeUnit.DAY)
        return CalendarRange(
            startMillis = monday.atStartOfDayIn(zone).toEpochMilliseconds(),
            endMillis = monday.plus(7, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds(),
            label = label,
        )
    }

    private fun monthRange(today: LocalDate, zone: TimeZone): CalendarRange {
        val first = LocalDate(today.year, today.month.number, 1)
        val next = if (today.month.number == 12) {
            LocalDate(today.year + 1, 1, 1)
        } else {
            LocalDate(today.year, today.month.number + 1, 1)
        }
        return CalendarRange(
            startMillis = first.atStartOfDayIn(zone).toEpochMilliseconds(),
            endMillis = next.atStartOfDayIn(zone).toEpochMilliseconds(),
            label = "本月",
        )
    }

    private fun containsAny(text: String, vararg words: String): Boolean = words.any { it in text }
}
