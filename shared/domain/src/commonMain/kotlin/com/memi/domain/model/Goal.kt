package com.memi.domain.model

import kotlinx.serialization.Serializable

/** 目标的来源：对别人的承诺 / 自己想做的事。 */
@Serializable
enum class GoalSource {
    PROMISE,
    SELF,
}

@Serializable
enum class GoalStatus {
    OPEN,
    DONE,
    CANCELLED,
}

/**
 * 可跟进的目标/承诺。它是一次性的事（与长期画像不同），有明确的完成状态与截止时间。
 * 由巩固流程从对话中抽取，由主动性引擎在临近/逾期时提醒。
 */
@Serializable
data class Goal(
    val id: String,
    val title: String,
    val source: GoalSource = GoalSource.PROMISE,
    val status: GoalStatus = GoalStatus.OPEN,
    val createdAt: Long,
    val dueAt: Long? = null,
    val completedAt: Long? = null,
    val note: String? = null,
    val sessionId: String? = null,
    val originalText: String? = null,
) {
    /** 距离截止的分钟数；无截止时间返回 null，逾期为负数。 */
    fun minutesUntilDue(now: Long): Int? =
        dueAt?.let { ((it - now) / 60_000L).toInt() }
}

/** LLM 抽取出的目标候选，dueHint 是原文里的时间表达，交给规则解析。 */
data class GoalCandidate(
    val title: String,
    val source: GoalSource = GoalSource.PROMISE,
    val dueHint: String? = null,
    val note: String? = null,
)
