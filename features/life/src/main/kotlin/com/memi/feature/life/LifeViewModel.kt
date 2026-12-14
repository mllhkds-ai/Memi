package com.memi.feature.life

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.capability.CapabilityGateway
import com.memi.domain.capability.CapabilityId
import com.memi.domain.capability.CapabilityState
import com.memi.domain.capability.CapabilityStatus
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.feature.FeatureToggles
import com.memi.domain.feature.LifeHintRepository
import com.memi.domain.health.HealthAccess
import com.memi.domain.health.HealthDataSource
import com.memi.domain.health.HealthSnapshot
import com.memi.domain.insight.LifeAnalysisSource
import com.memi.domain.insight.LifeObservation
import com.memi.domain.insight.ObservationEngine
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.notification.NotificationDigest
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class LifeUiState(
    val loaded: Boolean = false,
    val accessChecked: Boolean = false,
    val toggles: FeatureToggles = FeatureToggles(),
    val notificationAccess: Boolean = false,
    val usageAccess: Boolean = false,
    val notificationDigestText: String? = null,
    val notificationDigestLoading: Boolean = false,
    val observationText: String? = null,
    val observationLoading: Boolean = false,
    val healthAccess: HealthAccess? = null,
    val healthSnapshot: HealthSnapshot? = null,
    val healthLoading: Boolean = false,
    val periodicReviewText: String? = null,
    val periodicReviewLoading: Boolean = false,
    val monthlyReview: Boolean = false,
    val analysisAvailable: Boolean = false,
    val analysisText: String? = null,
    val analysisLoading: Boolean = false,
    val firstLoadFinished: Boolean = false,
    val dismissedHintSignature: String? = null,
) {
    /** 首帧还没拿到开关/权限时，先别按默认值渲染"未打开"。 */
    val initializing: Boolean
        get() = !loaded || !accessChecked

    val notificationReady: Boolean
        get() = toggles.notificationDigest && notificationAccess
    val observationReady: Boolean
        get() = toggles.observation && usageAccess
    val healthReady: Boolean
        get() = toggles.healthData && healthAccess == HealthAccess.GRANTED

    val hasContent: Boolean
        get() = notificationDigestText != null || observationText != null ||
            healthSnapshot != null || periodicReviewText != null
}

/**
 * 「生活」页只取内容，不放开关。
 *
 * 开关和权限在设置里；这里只回答三件事：能不能看、看到了什么、
 * 如果看不到，是「没打开」还是「还差一个允许」。
 */
class LifeViewModel(
    private val featureToggleRepository: FeatureToggleRepository,
    private val capabilityGateway: CapabilityGateway? = null,
    private val notificationDigestSource: NotificationDigestSource? = null,
    private val usageStatsSource: UsageStatsSource? = null,
    private val healthDataSource: HealthDataSource? = null,
    private val reviewRepository: ReviewRepository? = null,
    private val analysisSource: LifeAnalysisSource? = null,
    private val lifeHintRepository: LifeHintRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LifeUiState())
    val uiState: StateFlow<LifeUiState> = _uiState.asStateFlow()

    private var lastResumeAt = 0L
    private var lastUsage: UsageSnapshot? = null
    private var lastDigest: NotificationDigest? = null
    private var lastObservations: List<LifeObservation> = emptyList()

    init {
        _uiState.update { it.copy(analysisAvailable = analysisSource?.available == true) }
        viewModelScope.launch {
            featureToggleRepository.toggles.collect { toggles ->
                _uiState.update { it.copy(toggles = toggles, loaded = true) }
                loadAll()
            }
        }
        viewModelScope.launch {
            lifeHintRepository?.dismissedSignature?.collect { signature ->
                _uiState.update { it.copy(dismissedHintSignature = signature) }
            }
        }
        onResume()
    }

    /** 关掉顶部「还有几件事没准备好」提示；同一组提示下次进来也不再出现。 */
    fun dismissMissingHints(signature: String) {
        if (signature.isBlank()) return
        _uiState.update { it.copy(dismissedHintSignature = signature) }
        viewModelScope.launch {
            runCatching { lifeHintRepository?.dismiss(signature) }
        }
    }

    fun clearDismissedHints() {
        if (_uiState.value.dismissedHintSignature != null) {
            _uiState.update { it.copy(dismissedHintSignature = null) }
        }
        viewModelScope.launch {
            runCatching { lifeHintRepository?.clear() }
        }
    }

    fun onResume() {
        val now = System.currentTimeMillis()
        // 首帧 init 和 Lifecycle ON_RESUME 可能几乎同时到；短时间去重，避免重复查询。
        if (now - lastResumeAt < RESUME_DEBOUNCE_MS) return
        lastResumeAt = now
        viewModelScope.launch {
            refreshAccessInternal()
            loadAll()
        }
    }

    fun selectReview(monthly: Boolean) {
        if (_uiState.value.monthlyReview == monthly) return
        _uiState.update { it.copy(monthlyReview = monthly, periodicReviewText = null) }
        viewModelScope.launch { loadReviewInternal() }
    }

    fun analyzeLife() {
        val source = analysisSource ?: return
        if (!source.available || _uiState.value.analysisLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(analysisLoading = true, analysisText = null) }
            val usage = lastUsage ?: runCatching { usageStatsSource?.snapshot(7) }.getOrNull()
            val digest = lastDigest ?: runCatching { notificationDigestSource?.today() }.getOrNull()
            val observations = lastObservations.ifEmpty {
                ObservationEngine.observe(usage, digest)
            }
            val health = _uiState.value.healthSnapshot?.takeIf { it.available }
            val text = withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                runCatching { source.analyze(usage, digest, observations, health) }.getOrNull()
            }
            _uiState.update {
                it.copy(
                    analysisLoading = false,
                    analysisText = text ?: "这几天还看不太出来，等再多一点日子。",
                )
            }
        }
    }

    private suspend fun refreshAccessInternal() {
        val gateway = capabilityGateway
        if (gateway == null) {
            _uiState.update { it.copy(accessChecked = true) }
            return
        }
        val statuses = runCatching { gateway.statuses() }.getOrDefault(emptyList())
        _uiState.update {
            it.copy(
                accessChecked = true,
                notificationAccess = statuses.granted(CapabilityId.NOTIFICATION_ACCESS),
                usageAccess = statuses.granted(CapabilityId.USAGE_ACCESS),
            )
        }
    }

    private suspend fun loadAll() {
        // 开关/权限还没就绪时先不查，等 onResume 拿到状态后再统一查一次。
        if (!_uiState.value.loaded || !_uiState.value.accessChecked) return
        refreshHealthAccessInternal()
        loadNotificationDigestInternal()
        loadObservationInternal()
        loadHealthInternal()
        loadReviewInternal()
        _uiState.update { it.copy(firstLoadFinished = true) }
    }

    private suspend fun refreshHealthAccessInternal() {
        if (!_uiState.value.toggles.healthData) {
            _uiState.update { it.copy(healthAccess = null) }
            return
        }
        val access = healthDataSource?.let { source ->
            runCatching { source.access() }.getOrNull()
        } ?: HealthAccess.PROVIDER_UNAVAILABLE
        _uiState.update { it.copy(healthAccess = access) }
    }

    private suspend fun loadHealthInternal() {
        val state = _uiState.value
        if (!state.toggles.healthData) {
            _uiState.update { it.copy(healthSnapshot = null, healthLoading = false) }
            return
        }
        val source = healthDataSource
        if (source == null || state.healthAccess != HealthAccess.GRANTED) {
            _uiState.update { it.copy(healthSnapshot = null, healthLoading = false) }
            return
        }
        if (state.healthLoading) return
        _uiState.update { it.copy(healthLoading = true) }
        val snapshot = runCatching { source.snapshot() }.getOrNull()
        _uiState.update {
            // 读取期间用户可能已经把开关关掉了，别把旧结果再放回去。
            it.copy(
                healthLoading = false,
                healthSnapshot = if (it.toggles.healthData) snapshot else null,
            )
        }
    }

    private suspend fun loadNotificationDigestInternal() {
        val state = _uiState.value
        if (!state.notificationReady || state.notificationDigestLoading) return
        val source = notificationDigestSource ?: return
        _uiState.update { it.copy(notificationDigestLoading = true) }
        val digest = runCatching { source.today() }.getOrNull()
        _uiState.update {
            it.copy(
                notificationDigestLoading = false,
                notificationDigestText = digest?.let(NotificationDigestBuilder::render)
                    ?: "今天暂时读不到通知。",
            )
        }
    }

    private suspend fun loadObservationInternal() {
        val state = _uiState.value
        if (!state.observationReady || state.observationLoading) return
        val source = usageStatsSource ?: return
        _uiState.update { it.copy(observationLoading = true) }
        val usage = runCatching { source.snapshot(7) }.getOrNull()
        val digest = runCatching { notificationDigestSource?.today() }.getOrNull()
        val observations = ObservationEngine.observe(usage, digest)
        lastUsage = usage
        lastDigest = digest
        lastObservations = observations
        _uiState.update {
            it.copy(
                observationLoading = false,
                observationText = ObservationEngine.render(observations),
            )
        }
    }

    private suspend fun loadReviewInternal() {
        val state = _uiState.value
        if (!state.toggles.weeklyReview) {
            _uiState.update { it.copy(periodicReviewText = null, periodicReviewLoading = false) }
            return
        }
        val period = if (state.monthlyReview) ReviewPeriod.MONTH else ReviewPeriod.WEEK
        val stored = runCatching { reviewRepository?.latest(period) }.getOrNull()
        val maxAge = if (period == ReviewPeriod.MONTH) MONTH_REVIEW_MAX_AGE_MS else WEEK_REVIEW_MAX_AGE_MS
        val current = stored?.takeIf { System.currentTimeMillis() - it.generatedAt <= maxAge }
        _uiState.update {
            it.copy(
                periodicReviewLoading = false,
                periodicReviewText = current?.text,
            )
        }
    }

    private fun List<CapabilityStatus>.granted(id: CapabilityId): Boolean =
        firstOrNull { it.id == id }?.state == CapabilityState.GRANTED

    private companion object {
        const val RESUME_DEBOUNCE_MS = 800L
        const val ANALYSIS_TIMEOUT_MS = 20_000L
        const val WEEK_REVIEW_MAX_AGE_MS = 8L * 24 * 60 * 60 * 1000
        const val MONTH_REVIEW_MAX_AGE_MS = 31L * 24 * 60 * 60 * 1000
    }
}
