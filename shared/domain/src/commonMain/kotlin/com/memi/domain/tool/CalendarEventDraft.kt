package com.memi.domain.tool

import kotlinx.serialization.Serializable

/**
 * 待确认的日历事件草稿。只有用户确认后才会写入系统日历。
 * 会随卡片一起落库，进程重启后仍能继续确认。
 */
@Serializable
data class CalendarEventDraft(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val timezone: String,
    val location: String? = null,
)
