package com.memi.domain.feature

import kotlinx.coroutines.flow.StateFlow

/**
 * 会读系统数据的进阶能力开关。
 *
 * 默认全关（周回顾除外，它只读端内数据）：
 * 通知摘要和生活观察都需要额外系统权限，用户没主动打开之前，
 * 采集侧应该完全不落库，而不是「先采着，等用户关」。
 */
data class FeatureToggles(
    val observation: Boolean = false,
    val notificationDigest: Boolean = false,
    /** 运动与健康：只读 Health Connect 的汇总，默认关。 */
    val healthData: Boolean = false,
    /** 通知摘要打开后，是否每晚 22:00 自动发一条；默认开，用户可以单独关。 */
    val autoDigest: Boolean = true,
    val weeklyReview: Boolean = true,
)

interface FeatureToggleRepository {
    val toggles: StateFlow<FeatureToggles>

    suspend fun setObservation(enabled: Boolean)

    suspend fun setHealthData(enabled: Boolean)

    suspend fun setNotificationDigest(enabled: Boolean)

    suspend fun setAutoDigest(enabled: Boolean)

    suspend fun setWeeklyReview(enabled: Boolean)
}
