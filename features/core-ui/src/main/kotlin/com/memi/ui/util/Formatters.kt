package com.memi.ui.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val zone: ZoneId = ZoneId.systemDefault()
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val dateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
private val yearDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)

fun formatClock(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(zone).format(timeFormatter)

fun formatRelative(epochMillis: Long, now: Long = System.currentTimeMillis()): String {
    val instant = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val today = LocalDate.now(zone)
    val date = instant.toLocalDate()
    val diff = now - epochMillis
    return when {
        diff in 0..60_000 -> "刚刚"
        diff in 0..3_600_000 -> "${diff / 60_000} 分钟前"
        date == today -> "今天 ${instant.format(timeFormatter)}"
        date == today.minusDays(1) -> "昨天 ${instant.format(timeFormatter)}"
        date.year == today.year -> instant.format(dateTimeFormatter)
        else -> instant.format(yearDateTimeFormatter)
    }
}

fun formatDay(epochMillis: Long): String {
    val date = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${date.monthValue} 月 ${date.dayOfMonth} 日"
    }
}

fun daysTogether(firstEpochMillis: Long, now: Long = System.currentTimeMillis()): Int {
    if (firstEpochMillis <= 0L) return 0
    val first = Instant.ofEpochMilli(firstEpochMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return (today.toEpochDay() - first.toEpochDay()).toInt().coerceAtLeast(0) + 1
}
