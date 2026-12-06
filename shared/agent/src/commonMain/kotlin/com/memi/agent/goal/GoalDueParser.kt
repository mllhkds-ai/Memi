package com.memi.agent.goal

import com.memi.domain.model.TimeProvider
import kotlinx.datetime.number
import kotlinx.datetime.DateTimeUnit
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * 把承诺原文里的时间表达解析成截止时间戳。
 * 承诺多为日期级（「周末」「下周三」），没有钟点时默认当天 20:00。
 * 解析不出来的返回 null —— 该目标仍会被记录，只是不触发到期提醒。
 */
class GoalDueParser(private val time: TimeProvider) {
    fun parse(hint: String?, zone: TimeZone = TimeZone.currentSystemDefault()): Long? {
        if (hint.isNullOrBlank()) return null
        val text = hint.trim().lowercase()
        val now = Instant.fromEpochMilliseconds(time.nowMillis()).toLocalDateTime(zone)
        val today = now.date

        val date = findDate(text, today) ?: return null
        val hourMinute = findClock(text)
        val hour = hourMinute?.first ?: DEFAULT_HOUR
        val minute = hourMinute?.second ?: 0
        return date.atTime(hour, minute).toInstant(zone).toEpochMilliseconds()
    }

    private fun findDate(text: String, today: LocalDate): LocalDate? {
        RELATIVE.find(text)?.let { match ->
            val date = when (match.value) {
                "今天", "今晚", "today", "tonight" -> today
                "明天", "明早", "明晚", "tomorrow" -> today.plus(1, DateTimeUnit.DAY)
                "后天" -> today.plus(2, DateTimeUnit.DAY)
                "大后天" -> today.plus(3, DateTimeUnit.DAY)
                else -> today
            }
            return date
        }
        WEEKEND.find(text)?.let { match ->
            val isSunday = match.value.contains("星期天")
            val targetIso = if (isSunday) 7 else 6
            return resolveWeekday(today, targetIso, match.value.contains("下"))
        }
        WEEKDAY.find(text)?.let { match ->
            val targetIso = weekdayIndex(match.groupValues[2]) ?: return@let
            return resolveWeekday(today, targetIso, match.groupValues[1] == "下")
        }
        MONTH_END.find(text)?.let {
            return LocalDate(today.year, today.month.number, 1)
                .plus(1, DateTimeUnit.MONTH)
                .minus(1, DateTimeUnit.DAY)
        }
        EXPLICIT_DATE.find(text)?.let { match ->
            val month = match.groupValues[2].toIntOrNull() ?: return@let
            val day = match.groupValues[3].toIntOrNull() ?: return@let
            var year = match.groupValues[1].toIntOrNull() ?: today.year
            if (match.groupValues[1].isEmpty() && runCatching { LocalDate(year, month, day) }.getOrNull()?.let { it < today } == true) {
                year++
            }
            return runCatching { LocalDate(year, month, day) }.getOrNull()
        }
        DAYS_LATER.find(text)?.let { match ->
            val days = match.groupValues[1].toIntOrNull() ?: return@let
            if (days in 1..365) return today.plus(days, DateTimeUnit.DAY)
        }
        return null
    }

    private fun findClock(text: String): Pair<Int, Int>? {
        CLOCK.find(text)?.let { match ->
            var hour = match.groupValues[2].toIntOrNull() ?: return@let
            val minuteText = match.groupValues[3]
            val minute = when {
                minuteText == "半" -> 30
                else -> match.groupValues[4].toIntOrNull() ?: 0
            }
            when (match.groupValues[1]) {
                "下午", "傍晚", "晚上", "夜里" -> if (hour < 12) hour += 12
                "中午" -> if (hour in 1..6) hour += 12
            }
            if (hour in 0..23 && minute in 0..59) return hour to minute
        }
        return null
    }

    /** 以本周一为基准求目标星期几；「下周」额外加 7 天；本周已过则顺延一周。 */
    private fun resolveWeekday(today: LocalDate, targetIso: Int, nextWeek: Boolean): LocalDate {
        val todayIso = today.dayOfWeek.ordinal + 1
        val monday = today.minus(todayIso - 1, DateTimeUnit.DAY)
        var result = monday.plus(targetIso - 1 + if (nextWeek) 7 else 0, DateTimeUnit.DAY)
        if (!nextWeek && result < today) result = result.plus(7, DateTimeUnit.DAY)
        return result
    }

    private fun weekdayIndex(value: String): Int? = when (value) {
        "一" -> 1
        "二" -> 2
        "三" -> 3
        "四" -> 4
        "五" -> 5
        "六" -> 6
        "日", "天" -> 7
        else -> null
    }

    private companion object {
        const val DEFAULT_HOUR = 20
        val RELATIVE = Regex("大后天|后天|明晚|明早|明天|今晚|今天|tomorrow|tonight|today")
        val WEEKEND = Regex("(下)?(?:个)?周末|(下)?(?:个)?星期天")
        val WEEKDAY = Regex("(下)?(?:个)?(?:周|星期|礼拜)([一二三四五六日天])")
        val MONTH_END = Regex("月底|月末|这个月底")
        val EXPLICIT_DATE = Regex("(?:(\\d{4})年)?(\\d{1,2})月(\\d{1,2})[日号]")
        val DAYS_LATER = Regex("(\\d+)天后")
        val CLOCK = Regex("(上午|早上|中午|下午|傍晚|晚上|夜里)?\\s*(\\d{1,2})\\s*[点時时]\\s*(半|(\\d{1,2})分?)?")
    }
}
