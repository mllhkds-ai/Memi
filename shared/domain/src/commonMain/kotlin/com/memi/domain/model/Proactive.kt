package com.memi.domain.model

import kotlinx.serialization.Serializable

/**
 * 主动性分级：越往上，失败代价越高，需要的授权越强。
 * REMIND/SUGGEST 是低风险，可直接展示；CONFIRM 需要用户点头；AUTONOMOUS 需显式规则。
 */
@Serializable
enum class ProactiveLevel {
    REMIND,
    SUGGEST,
    CONFIRM,
    AUTONOMOUS,
}

@Serializable
enum class ProactiveKind {
    CALENDAR_UPCOMING,
    PROMISE_DUE,
    DAILY_REVIEW,
}

@Serializable
enum class ProactiveStatus {
    PENDING,
    SHOWN,
    DISMISSED,
    ACTED,
}

/** 引擎产出的一条主动建议，落库后由 UI 消费。 */
@Serializable
data class ProactiveSuggestion(
    val id: String,
    val kind: ProactiveKind,
    val level: ProactiveLevel,
    val status: ProactiveStatus = ProactiveStatus.PENDING,
    val title: String,
    val body: String,
    val createdAt: Long,
    val triggerAt: Long,
    val eventStartAt: Long? = null,
    val relatedId: String? = null,
    /** 去重键，例如 calendar 事件 id + 提醒窗口。 */
    val dedupeKey: String,
) {
    /** 失败代价映射：日程临近提醒只到 SUGGEST，不触碰系统写入。 */
    val maxLevel: ProactiveLevel
        get() = when (kind) {
            ProactiveKind.CALENDAR_UPCOMING -> ProactiveLevel.SUGGEST
            ProactiveKind.PROMISE_DUE -> ProactiveLevel.REMIND
            ProactiveKind.DAILY_REVIEW -> ProactiveLevel.REMIND
        }
}

/** 日历结构化的近期事件，作为主动性引擎的输入。 */
data class CalendarUpcoming(
    val eventId: String,
    val title: String,
    val startAt: Long,
    val location: String? = null,
    val minutesUntilStart: Int,
)
