package com.memi.data

import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.feature.FeatureToggles
import com.memi.platform.KeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 轻量开关存储。单独放一个仓库而不是塞进 AppSettings：
 * 这些开关和模型配置无关，也不该跟着备份/恢复一起漂移。
 */
class DefaultFeatureToggleRepository(
    private val keyValueStore: KeyValueStore,
) : FeatureToggleRepository {

    private val _toggles = MutableStateFlow(load())
    override val toggles: StateFlow<FeatureToggles> = _toggles.asStateFlow()

    override suspend fun setObservation(enabled: Boolean) {
        keyValueStore.putString(KEY_OBSERVATION, enabled.toString())
        _toggles.value = _toggles.value.copy(observation = enabled)
    }

    override suspend fun setHealthData(enabled: Boolean) {
        keyValueStore.putString(KEY_HEALTH_DATA, enabled.toString())
        _toggles.value = _toggles.value.copy(healthData = enabled)
    }

    override suspend fun setNotificationDigest(enabled: Boolean) {
        keyValueStore.putString(KEY_NOTIFICATION_DIGEST, enabled.toString())
        _toggles.value = _toggles.value.copy(notificationDigest = enabled)
    }

    override suspend fun setAutoDigest(enabled: Boolean) {
        keyValueStore.putString(KEY_AUTO_DIGEST, enabled.toString())
        _toggles.value = _toggles.value.copy(autoDigest = enabled)
    }

    override suspend fun setWeeklyReview(enabled: Boolean) {
        keyValueStore.putString(KEY_WEEKLY_REVIEW, enabled.toString())
        _toggles.value = _toggles.value.copy(weeklyReview = enabled)
    }

    private fun load(): FeatureToggles {
        val defaults = FeatureToggles()
        return FeatureToggles(
            observation = keyValueStore.getString(KEY_OBSERVATION)
                ?.toBooleanStrictOrNull() ?: defaults.observation,
            notificationDigest = keyValueStore.getString(KEY_NOTIFICATION_DIGEST)
                ?.toBooleanStrictOrNull() ?: defaults.notificationDigest,
            healthData = keyValueStore.getString(KEY_HEALTH_DATA)
                ?.toBooleanStrictOrNull() ?: defaults.healthData,
            autoDigest = keyValueStore.getString(KEY_AUTO_DIGEST)
                ?.toBooleanStrictOrNull() ?: defaults.autoDigest,
            weeklyReview = keyValueStore.getString(KEY_WEEKLY_REVIEW)
                ?.toBooleanStrictOrNull() ?: defaults.weeklyReview,
        )
    }

    private companion object {
        const val KEY_OBSERVATION = "feature.observation"
        const val KEY_HEALTH_DATA = "feature.health_data"
        const val KEY_NOTIFICATION_DIGEST = "feature.notification_digest"
        const val KEY_AUTO_DIGEST = "feature.auto_digest"
        const val KEY_WEEKLY_REVIEW = "feature.weekly_review"
    }
}
