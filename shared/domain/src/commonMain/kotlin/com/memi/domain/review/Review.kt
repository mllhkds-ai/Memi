package com.memi.domain.review

import com.memi.domain.health.HealthPeriodSummary
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.notification.NotificationDigest
import kotlinx.serialization.Serializable

@Serializable
enum class ReviewPeriod { DAY, WEEK, MONTH }

/**
 * 一次回顾的共享素材。
 *
 * 每日回顾和「生活」页的周/月回顾都用这一份口径：
 * - 轮次按 turnId 去重，不再把连发的三条消息算成三轮；
 * - 周/月额外带生活页的用量与通知聚合。
 */
data class ReviewMaterial(
    val period: ReviewPeriod,
    val startMillis: Long,
    val endMillis: Long,
    val userTurns: Int,
    val activeDays: Int,
    val newMemories: Int,
    val topMemory: String?,
    val usage: UsageSnapshot? = null,
    val notifications: NotificationDigest? = null,
    val health: HealthPeriodSummary? = null,
)

@Serializable
data class StoredReview(
    val period: ReviewPeriod,
    val text: String,
    val periodStart: Long,
    val periodEnd: Long,
    val generatedAt: Long,
)

interface ReviewRepository {
    suspend fun latest(period: ReviewPeriod): StoredReview?

    suspend fun save(review: StoredReview)
}

/** 周/月回顾的固定时间调度口子（Android 侧用 AlarmManager 实现）。 */
interface ReviewScheduler {
    fun refresh()
}

/** 定时任务只依赖这个接口，不关心是模型写还是本地兜底。 */
interface ReviewGenerator {
    suspend fun generate(period: ReviewPeriod): StoredReview?
}
