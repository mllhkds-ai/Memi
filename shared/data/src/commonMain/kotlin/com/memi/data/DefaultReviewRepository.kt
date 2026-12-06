package com.memi.data

import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewRepository
import com.memi.domain.review.StoredReview
import com.memi.platform.KeyValueStore
import kotlinx.serialization.json.Json

/**
 * 周/月回顾的本地缓存。
 *
 * 只存两封信（周/月）和它们的生成时间；不进主库，也不随备份漂移。
 */
class DefaultReviewRepository(
    private val keyValueStore: KeyValueStore,
) : ReviewRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun latest(period: ReviewPeriod): StoredReview? {
        val raw = keyValueStore.getString(key(period))?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { json.decodeFromString(StoredReview.serializer(), raw) }.getOrNull()
    }

    override suspend fun save(review: StoredReview) {
        keyValueStore.putString(
            key(review.period),
            json.encodeToString(StoredReview.serializer(), review),
        )
    }

    private fun key(period: ReviewPeriod): String = when (period) {
        ReviewPeriod.WEEK -> KEY_WEEK
        ReviewPeriod.MONTH -> KEY_MONTH
        ReviewPeriod.DAY -> KEY_DAY
    }

    private companion object {
        const val KEY_WEEK = "review.week"
        const val KEY_MONTH = "review.month"
        const val KEY_DAY = "review.day"
    }
}
