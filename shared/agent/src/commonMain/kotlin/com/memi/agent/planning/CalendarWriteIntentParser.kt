package com.memi.agent.planning

import com.memi.domain.tool.CalendarEventDraft
import kotlinx.datetime.number
import kotlinx.datetime.DateTimeUnit
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * 日历写入的规则解析。只处理明确的新建意图和常见时间表达；
 * 解析失败不猜测，交给上层追问，等用户确认后才写入。
 */
object CalendarWriteIntentParser {
    private val triggers = listOf(
        "帮我约", "帮我安排", "给我安排", "帮我加", "加个日程", "添加日程",
        "新建日程", "创建日程", "添加到日历", "加到日历", "约个", "约一下",
        "schedule a", "book a", "create event", "add to calendar",
    )
    private val relativeDate = Regex("今天|明天|后天|today|tomorrow", RegexOption.IGNORE_CASE)
    private val weekdayDate = Regex("(下)?(?:个)?(?:周|星期|礼拜)([一二三四五六日天])")
    private val explicitDate = Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日")
    private val slashDate = Regex("(\\d{1,2})[/-](\\d{1,2})")
    private val englishTime = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)", RegexOption.IGNORE_CASE)
    private val colonTime = Regex("(\\d{1,2})[:：](\\d{2})")
    private val chineseTime = Regex(
        "(上午|早上|中午|下午|傍晚|晚上|夜里)?\\s*(\\d{1,2})\\s*[点時时]\\s*(半|(\\d{1,2})\\s*分?)?",
    )
    private val titleNoise = listOf(
        "帮我约", "帮我安排", "给我安排", "帮我加", "加个日程", "添加日程",
        "新建日程", "创建日程", "添加到日历", "加到日历", "约一下", "约个",
        "帮我", "安排", "日程", "日历", "一个", "个",
        "schedule a", "book a", "create event", "add to calendar",
        "at", "on", "to", "please",
    )

    fun parse(
        raw: String,
        nowMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): CalendarEventDraft? {
        val text = raw.trim()
        val lower = text.lowercase()
        if (text.isEmpty() || triggers.none { it in lower }) return null

        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        val dateMatch = findDate(text, today) ?: return null
        var working = text.removeRange(dateMatch.range)
        val timeMatch = findTime(working) ?: return null
        working = working.removeRange(timeMatch.range)

        val title = extractTitle(working)
        val start = LocalDateTime(
            year = dateMatch.date.year,
            month = dateMatch.date.month.number,
            day = dateMatch.date.day,
            hour = timeMatch.hour,
            minute = timeMatch.minute,
        ).toInstant(zone)
        val end = start.plus(60, DateTimeUnit.MINUTE)
        return CalendarEventDraft(
            title = title,
            startMillis = start.toEpochMilliseconds(),
            endMillis = end.toEpochMilliseconds(),
            timezone = zone.id,
        )
    }

    fun formatDraftTime(
        draft: CalendarEventDraft,
        nowMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = formatClockTime(draft.startMillis, nowMillis, zone)

    /**
     * 把一个时刻说成「今天 16:45」「明天 08:00」。
     *
     * 倒计时卡和日程卡都要用：只写"25 分钟后"的话，用户得自己心算到几点；
     * 只写"16:45"的话，跨天时又看不出是不是明天。两个都给才不用动脑。
     */
    fun formatClockTime(
        millis: Long,
        nowMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        val start = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        val dayLabel = when (start.date) {
            today -> "今天"
            today.plus(1, DateTimeUnit.DAY) -> "明天"
            today.plus(2, DateTimeUnit.DAY) -> "后天"
            else -> "${start.month.number} 月 ${start.day} 日"
        }
        val hour = start.hour.toString().padStart(2, '0')
        val minute = start.minute.toString().padStart(2, '0')
        return "$dayLabel $hour:$minute"
    }

    private fun findDate(text: String, today: LocalDate): DateMatch? {
        relativeDate.find(text)?.let { match ->
            val date = when (match.value.lowercase()) {
                "明天", "tomorrow" -> today.plus(1, DateTimeUnit.DAY)
                "后天" -> today.plus(2, DateTimeUnit.DAY)
                else -> today
            }
            return DateMatch(match.range, date)
        }
        weekdayDate.find(text)?.let { match ->
            val target = weekdayIndex(match.groupValues[2]) ?: return@let
            val currentIso = today.dayOfWeek.ordinal + 1
            val date = if (match.groupValues[1] == "下") {
                val monday = today.minus(today.dayOfWeek.ordinal, DateTimeUnit.DAY)
                monday.plus(7 + target - 1, DateTimeUnit.DAY)
            } else {
                today.plus((target - currentIso + 7) % 7, DateTimeUnit.DAY)
            }
            return DateMatch(match.range, date)
        }
        explicitDate.find(text)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val date = resolveDate(today.year, month, day, today) ?: return@let
            return DateMatch(match.range, date)
        }
        slashDate.find(text)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val date = resolveDate(today.year, month, day, today) ?: return@let
            return DateMatch(match.range, date)
        }
        return null
    }

    private fun findTime(text: String): TimeMatch? {
        englishTime.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val period = match.groupValues[3].lowercase()
            val normalized = when {
                period == "pm" && hour < 12 -> hour + 12
                period == "am" && hour == 12 -> 0
                else -> hour
            }
            if (normalized !in 0..23 || minute !in 0..59) return@let
            return TimeMatch(match.range, normalized, minute)
        }
        colonTime.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: return@let
            if (hour !in 0..23 || minute !in 0..59) return@let
            return TimeMatch(match.range, hour, minute)
        }
        chineseTime.find(text)?.let { match ->
            val period = match.groupValues[1]
            val hourValue = match.groupValues[2].toIntOrNull() ?: return@let
            val minuteText = match.groupValues[3]
            val minute = when {
                minuteText == "半" -> 30
                else -> match.groupValues[4].toIntOrNull() ?: 0
            }
            val normalized = when (period) {
                "下午", "傍晚", "晚上", "夜里" -> if (hourValue < 12) hourValue + 12 else hourValue
                "中午" -> if (hourValue in 1..6) hourValue + 12 else hourValue
                else -> hourValue
            }
            if (normalized !in 0..23 || minute !in 0..59) return@let
            return TimeMatch(match.range, normalized, minute)
        }
        return null
    }

    private fun extractTitle(text: String): String {
        var title = text
        titleNoise.forEach { noise ->
            title = title.replace(Regex(Regex.escape(noise), RegexOption.IGNORE_CASE), " ")
        }
        title = title
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('，', ',', '。', '.', '！', '!', '？', '?', '：', ':', '-', ' ')
            .removePrefix("个")
            .trim()
            .removePrefix("的")
            .trim()
        return title.take(40).ifBlank { "新日程" }
    }

    private fun resolveDate(year: Int, month: Int, day: Int, today: LocalDate): LocalDate? {
        val candidate = runCatching { LocalDate(year, month, day) }.getOrNull() ?: return null
        if (candidate >= today) return candidate
        return runCatching { LocalDate(year + 1, month, day) }.getOrNull()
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

    private data class DateMatch(val range: IntRange, val date: LocalDate)

    private data class TimeMatch(val range: IntRange, val hour: Int, val minute: Int)
}
