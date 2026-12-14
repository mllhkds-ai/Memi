package com.memi.agent.review

import com.memi.domain.health.HealthDataSource
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.MessageRole
import com.memi.domain.model.TimeProvider
import com.memi.domain.model.userFacingContent
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.review.ReviewMaterial
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.text.TextSignals
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/**
 * 每日/周/月回顾的共享素材构建。
 *
 * 只在这里定义「轮」「活跃天」「新记忆」的口径，避免每日回顾和周回顾各算一套。
 */
class ReviewMaterialBuilder(
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val usageStatsSource: UsageStatsSource? = null,
    private val notificationDigestSource: NotificationDigestSource? = null,
    private val healthDataSource: HealthDataSource? = null,
) {

    suspend fun build(
        period: ReviewPeriod,
        excludeMessageId: String? = null,
        includeLifeData: Boolean = period != ReviewPeriod.DAY,
    ): ReviewMaterial {
        val now = time.nowMillis()
        val days = when (period) {
            ReviewPeriod.DAY -> 1
            ReviewPeriod.WEEK -> 7
            ReviewPeriod.MONTH -> 30
        }
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
        val start = today
            .minus(days - 1, DateTimeUnit.DAY)
            .atStartOfDayIn(zone)
            .toEpochMilliseconds()

        val messages = runCatching { conversationRepository.messagesSince(start) }
            .getOrDefault(emptyList())
            .filter { it.id != excludeMessageId && it.role != MessageRole.SYSTEM }
        val userMessages = messages.filter { it.role == MessageRole.USER }
        val userTurns = userMessages.map { it.turnId }.distinct().size
        val activeDays = userMessages
            .map { Instant.fromEpochMilliseconds(it.createdAt).toLocalDateTime(zone).date }
            .distinct()
            .size

        val memories = runCatching {
            memoryRepository.all().filter {
                it.createdAt >= start &&
                    it.status == MemoryStatus.ACTIVE &&
                    it.category != MemoryCategory.SUMMARY
            }
        }.getOrDefault(emptyList())
        val topMemory = memories
            .maxByOrNull { it.importance }
            ?.userFacingContent()
            ?.let { TextSignals.compact(it, 40) }

        val usage = if (includeLifeData) {
            runCatching { usageStatsSource?.snapshot(days) }.getOrNull()
        } else {
            null
        }
        val notifications = if (includeLifeData) {
            runCatching { notificationDigestSource?.between(start, now) }.getOrNull()
        } else {
            null
        }
        val health = if (includeLifeData) {
            runCatching { healthDataSource?.periodSummary(days) }.getOrNull()
        } else {
            null
        }

        return ReviewMaterial(
            period = period,
            startMillis = start,
            endMillis = now,
            userTurns = userTurns,
            activeDays = activeDays,
            newMemories = memories.size,
            topMemory = topMemory,
            usage = usage,
            notifications = notifications,
            health = health,
        )
    }
}
