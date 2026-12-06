package com.memi.domain.tool

import com.memi.domain.model.CalendarUpcoming

enum class ToolKind {
    TIMER,
    CALENDAR_QUERY,
    CALENDAR_WRITE,
    DAILY_REVIEW,
    INSIGHT,
    NOTIFICATION,
    GENERIC,
}

/**
 * 工具执行的结构化结果。
 *
 * [ToolExecution.message] 是给模型看的一句话，卡片不能靠它反解字段——倒计时需要
 * notificationId 才能取消，日历写入需要 eventId 才能跳转，所以句柄单独放在这里。
 */
sealed interface ToolData {
    data class Timer(
        val triggerAt: Long,
        val notificationId: Int,
        val minutes: Int,
        val label: String?,
    ) : ToolData

    data class CalendarEvent(
        val eventId: Long,
        val title: String,
        val startMillis: Long,
        val endMillis: Long,
    ) : ToolData

    data class CalendarQuery(
        val count: Int,
        val items: List<CalendarUpcoming> = emptyList(),
    ) : ToolData
}

data class ToolExecution(
    val success: Boolean,
    val message: String,
    val kind: ToolKind = ToolKind.GENERIC,
    val data: ToolData? = null,
    /**
     * 失败时给用户看的下一步。
     * 由执行器给，因为只有它知道为什么失败：没权限、没日历账户、
     * 系统拒绝精确闹钟，对应的动作完全不一样。
     */
    val nextStep: String? = null,
)

data class CalendarRange(
    val startMillis: Long,
    val endMillis: Long,
    val label: String,
)

/**
 * Tier 1/2 端侧工具的执行业务边界。
 * 纯 Kotlin 规则负责路由，平台实现只做系统调用，不经过云端。
 */
interface AssistantToolExecutor {
    suspend fun setTimer(minutes: Int, label: String?): ToolExecution

    /**
     * 按绝对时刻排提醒。
     *
     * 「明天下午三点」这类固定钟点不能先换算成"多少分钟后"再由执行器二次取整：
     * 中间隔一次 `now()`，卡片时间和真实闹钟就会差一分钟。裁决层算好 epoch，执行器只负责落地。
     */
    suspend fun setTimerAt(triggerAt: Long, label: String?): ToolExecution {
        val delta = triggerAt - System.currentTimeMillis()
        val minutes = ((delta + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        return setTimer(minutes, label)
    }

    suspend fun queryCalendar(range: CalendarRange): ToolExecution =
        ToolExecution(false, "日历能力暂不可用", ToolKind.CALENDAR_QUERY)

    suspend fun createCalendarEvent(draft: CalendarEventDraft): ToolExecution =
        ToolExecution(false, "日历写入暂不可用", ToolKind.CALENDAR_WRITE)

    /** 取消已经排上的倒计时。返回是否真的撤掉了。 */
    suspend fun cancelTimer(notificationId: Int): Boolean = false

    /** 结构化查询近期日程，供主动性引擎判断「临近」；默认不支持。 */
    suspend fun upcomingEvents(
        fromMillis: Long,
        toMillis: Long,
        limit: Int = 20,
    ): List<CalendarUpcoming> = emptyList()

    /**
     * 生活观察：作息、屏幕时间、通知量。
     *
     * 返回 null 表示「现在读不到/没打开」；返回空字符串表示「读到了，但今天没有
     * 值得说的事」。调用方不要用空列表反推成「今天没用手机」。
     */
    suspend fun lifeObservations(): ToolExecution =
        ToolExecution(false, "生活观察暂不可用", ToolKind.INSIGHT)

    /** 今天的通知摘要：只统计数量/类别/应用，不撤回、不读正文。 */
    suspend fun notificationDigest(): ToolExecution =
        ToolExecution(false, "通知摘要暂不可用", ToolKind.NOTIFICATION)
}
