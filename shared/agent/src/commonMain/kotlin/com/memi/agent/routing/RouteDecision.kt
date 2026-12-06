package com.memi.agent.routing

import com.memi.agent.perception.Intent

/**
 * 语义路由允许触发的工具白名单。
 *
 * 刻意不包含 calendar.write：写日历必须走规则解析 + 用户确认（HITL），
 * 不能让一次概率性的分类直接产生副作用。分类器只能在本地读取和计时器之间选。
 */
enum class RoutedTool(val id: String) {
    TIMER("timer"),
    CALENDAR_QUERY("calendar.query"),
    DAILY_REVIEW("review.today"),
    INSIGHT("insight.summary"),
    NOTIFICATION("notification.summary"),
    ;

    companion object {
        fun fromId(raw: String?): RoutedTool? =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() }
    }
}

/** 给分类器看的工具说明。参数要求写在这里，prompt 里不再硬编码一份。 */
fun RoutedTool.menuDescription(): String = when (this) {
    RoutedTool.TIMER ->
        "倒计时提醒。必须给出 time_expr（原文里表示时间的那一段，逐字摘抄，" +
            "比如“10分钟后”“明天下午三点”）和 label（提醒的事，比如“喝水”）。" +
            "不要自己换算成分钟，也不要补原文没有的日期。"
    RoutedTool.CALENDAR_QUERY -> "查询日程。"
    RoutedTool.DAILY_REVIEW -> "回顾今天。"
    RoutedTool.INSIGHT -> "看最近的生活状态（作息、屏幕时间、通知量）。只有在对方明确问自己最近怎么样、" +
        "作息/睡眠/屏幕时间/是不是很累时才用；不要主动查。"
    RoutedTool.NOTIFICATION -> "看今天的通知摘要（数量、类别、最多应用）。只在对方明确问" +
        "「今天通知多不多」「消息好吵」「哪些应用老发通知」时才用；不要主动查。"
}

/**
 * 分类器只负责"哪一段是时间"，不负责"排到哪一刻"。
 *
 * 以前的 `minutes` 让模型做日期算术：跨天会错、超过 240 分钟会被丢，
 * 还没法表达"一点，但不知道凌晨还是下午"。绝对时刻现在统一由 ReminderResolver 算。
 */
data class RoutedTimerArgs(
    val timeExpr: String,
    val label: String?,
)

/** 一次语义分类的结果；[confidence] 低于阈值时上层会直接忽略。 */
data class RouteDecision(
    val intent: Intent,
    val skillIds: List<String>,
    val tool: RoutedTool?,
    val timer: RoutedTimerArgs?,
    val confidence: Float,
    val reason: String,
)
