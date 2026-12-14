package com.memi.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.capability.CapabilityGateway
import com.memi.domain.capability.CapabilityId
import com.memi.domain.capability.CapabilityStatus
import com.memi.domain.capability.ShizukuStatus
import com.memi.domain.diagnostics.DiagnosticsStore
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.feature.FeatureToggles
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.ModelCatalog
import com.memi.domain.model.PersonaDraft
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.review.ReviewScheduler
import com.memi.domain.skill.SkillManifest
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.SkillSettingsRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.feature.backup.AutoSnapshotStore
import com.memi.feature.backup.SnapshotReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SkillToggle(
    val manifest: SkillManifest,
    val enabled: Boolean,
)

data class SettingsUiState(
    val loaded: Boolean = false,
    val personaName: String = PersonaDraft.DEFAULT_NAME,
    val providerId: String = ModelCatalog.CUSTOM_PROVIDER_ID,
    val baseUrl: String = "",
    val model: String = "",
    val apiKeyInput: String = "",
    val temperature: Float = 0.8f,
    val enableThinking: Boolean = false,
    val hasApiKey: Boolean = false,
    val keyHost: String? = null,
    val autoPlayTts: Boolean = false,

    // 已保存的基线：用来判断"有没有没保存的改动"，按钮才有依据可禁用。
    val savedBaseUrl: String = "",
    val savedModel: String = "",
    val savedTemperature: Float = 0.8f,
    val savedThinking: Boolean = false,

    val saving: Boolean = false,
    val testing: Boolean = false,
    val testSucceeded: Boolean? = null,
    val testMessage: String? = null,

    /** 字段级校验结果，直接在输入框下面显示，不用滚回页面顶部找报错。 */
    val baseUrlError: String? = null,
    val modelError: String? = null,

    val notice: String? = null,
    val error: String? = null,
    val skillToggles: List<SkillToggle> = emptyList(),
    val audits: List<AgentAuditEntry> = emptyList(),
    val showClearChatConfirm: Boolean = false,
    val showClearMemoryConfirm: Boolean = false,
    val showClearAuditConfirm: Boolean = false,
    val showClearApiKeyConfirm: Boolean = false,
    val hasCrash: Boolean = false,

    // 系统与提醒：仍留在设置页，因为它们不是「生活」功能
    val shizuku: ShizukuStatus = ShizukuStatus(),
    val capabilities: List<CapabilityStatus> = emptyList(),
    val capabilityBusy: CapabilityId? = null,
    val capabilityNotice: String? = null,
    val featureToggles: FeatureToggles = FeatureToggles(),
) {
    /** 有没有未保存的模型配置改动。 */
    val hasUnsavedChanges: Boolean
        get() = baseUrl.trim().removeSuffix("/") != savedBaseUrl.trim().removeSuffix("/") ||
            model.trim() != savedModel ||
            temperature != savedTemperature ||
            enableThinking != savedThinking ||
            apiKeyInput.isNotBlank()
}

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val personaRepository: PersonaRepository,
    private val languageModel: LanguageModel,
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val allSkills: List<SkillManifest>,
    private val skillSettingsRepository: SkillSettingsRepository,
    private val auditRepository: AgentAuditRepository,
    private val intentionRepository: IntentionRepository? = null,
    private val goalRepository: GoalRepository? = null,
    private val recollectionRepository: com.memi.domain.repository.RecollectionRepository? = null,
    private val localDataEvents: LocalDataEvents? = null,
    private val diagnosticsStore: DiagnosticsStore? = null,
    private val autoSnapshotStore: AutoSnapshotStore? = null,
    private val capabilityGateway: CapabilityGateway? = null,
    private val featureToggleRepository: FeatureToggleRepository? = null,
    private val digestScheduler: DigestScheduler? = null,
    private val reviewScheduler: ReviewScheduler? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(skillToggles = allSkills.map { SkillToggle(it, it.enabledByDefault) }),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            skillSettingsRepository.enabledSkillIds.collect { enabled ->
                _uiState.update { state ->
                    state.copy(
                        skillToggles = allSkills.map { SkillToggle(it, it.id in enabled) },
                    )
                }
            }
        }
        viewModelScope.launch {
            auditRepository.observeRecent(8).collect { entries ->
                _uiState.update { it.copy(audits = entries) }
            }
        }
        viewModelScope.launch {
            personaRepository.observeCore().collect { persona ->
                _uiState.update { it.copy(personaName = persona.name) }
            }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { current ->
                    if (!current.loaded) {
                        current.copy(
                            loaded = true,
                            providerId = ModelCatalog.providerFor(settings.baseUrl)?.id
                                ?: ModelCatalog.CUSTOM_PROVIDER_ID,
                            baseUrl = settings.baseUrl,
                            model = settings.model,
                            temperature = settings.temperature,
                            enableThinking = settings.enableThinking,
                            hasApiKey = settings.hasApiKey,
                            keyHost = settings.keyHost,
                            autoPlayTts = settings.autoPlayTts,
                            savedBaseUrl = settings.baseUrl,
                            savedModel = settings.model,
                            savedTemperature = settings.temperature,
                            savedThinking = settings.enableThinking,
                        )
                    } else {
                        current.copy(
                            hasApiKey = settings.hasApiKey,
                            keyHost = settings.keyHost,
                            autoPlayTts = settings.autoPlayTts,
                        )
                    }
                }
            }
        }
        // 备份恢复会把模型配置一起换掉：表单要跟着基线一起重置，不能留着旧地址。
        viewModelScope.launch {
            localDataEvents?.dataRestored?.collect { resyncFromRepository() }
        }
        // 崩溃记录在设置页露一条入口：不用记住隐藏手势也能找到诊断。
        viewModelScope.launch {
            diagnosticsStore?.crash?.collect { crash ->
                _uiState.update { it.copy(hasCrash = crash != null) }
            }
        }
        viewModelScope.launch {
            capabilityGateway?.shizuku?.collect { status ->
                _uiState.update { it.copy(shizuku = status) }
            }
        }
        viewModelScope.launch {
            featureToggleRepository?.toggles?.collect { toggles ->
                _uiState.update { it.copy(featureToggles = toggles) }
            }
        }
        refreshCapabilities()
    }

    fun refreshCapabilities() {
        val gateway = capabilityGateway ?: return
        viewModelScope.launch {
            runCatching { gateway.statuses() }.onSuccess { statuses ->
                _uiState.update { it.copy(capabilities = statuses) }
            }
        }
    }

    fun requestCapability(id: CapabilityId) {
        val gateway = capabilityGateway ?: return
        if (_uiState.value.capabilityBusy != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(capabilityBusy = id, capabilityNotice = null) }
            val result = runCatching { gateway.request(id) }.getOrElse { error ->
                com.memi.domain.capability.CapabilityResult(
                    success = false,
                    message = error.message ?: "开启失败",
                )
            }
            val statuses = runCatching { gateway.statuses() }.getOrElse {
                _uiState.value.capabilities
            }
            _uiState.update {
                it.copy(
                    capabilityBusy = null,
                    capabilities = statuses,
                    capabilityNotice = result.message,
                )
            }
        }
    }

    fun requestShizukuPermission() {
        capabilityGateway?.requestShizukuPermission()
    }

    fun setNotificationDigest(enabled: Boolean) {
        viewModelScope.launch {
            featureToggleRepository?.setNotificationDigest(enabled)
            skillSettingsRepository.setSkillEnabled(SKILL_NOTIFICATION, enabled)
            digestScheduler?.refresh()
        }
    }

    fun setAutoDigest(enabled: Boolean) {
        viewModelScope.launch {
            featureToggleRepository?.setAutoDigest(enabled)
            digestScheduler?.refresh()
        }
    }

    fun setObservation(enabled: Boolean) {
        viewModelScope.launch {
            featureToggleRepository?.setObservation(enabled)
            skillSettingsRepository.setSkillEnabled(SKILL_OBSERVATION, enabled)
        }
    }

    fun setHealthData(enabled: Boolean) {
        viewModelScope.launch {
            featureToggleRepository?.setHealthData(enabled)
        }
    }

    fun setWeeklyReview(enabled: Boolean) {
        viewModelScope.launch {
            featureToggleRepository?.setWeeklyReview(enabled)
            reviewScheduler?.refresh()
        }
    }

    private fun resyncFromRepository() {
        val settings = settingsRepository.settings.value
        _uiState.update {
            it.copy(
                loaded = true,
                providerId = ModelCatalog.providerFor(settings.baseUrl)?.id
                    ?: ModelCatalog.CUSTOM_PROVIDER_ID,
                baseUrl = settings.baseUrl,
                model = settings.model,
                temperature = settings.temperature,
                enableThinking = settings.enableThinking,
                hasApiKey = settings.hasApiKey,
                keyHost = settings.keyHost,
                autoPlayTts = settings.autoPlayTts,
                savedBaseUrl = settings.baseUrl,
                savedModel = settings.model,
                savedTemperature = settings.temperature,
                savedThinking = settings.enableThinking,
                apiKeyInput = "",
                baseUrlError = null,
                modelError = null,
                testMessage = null,
                testSucceeded = null,
                saving = false,
                testing = false,
            )
        }
    }

    fun onProviderSelect(providerId: String) {
        val provider = ModelCatalog.providerById(providerId) ?: return
        _uiState.update { current ->
            val nextBaseUrl = if (provider.id == ModelCatalog.CUSTOM_PROVIDER_ID) {
                current.baseUrl
            } else {
                provider.baseUrl
            }
            val nextModel = provider.models.firstOrNull()?.id ?: current.model
            current.copy(
                providerId = provider.id,
                baseUrl = nextBaseUrl,
                model = nextModel,
                baseUrlError = null,
                modelError = null,
                testMessage = null,
                testSucceeded = null,
            )
        }
    }

    fun onBaseUrlChange(value: String) {
        val detected = ModelCatalog.providerFor(value)?.id ?: ModelCatalog.CUSTOM_PROVIDER_ID
        _uiState.update {
            it.copy(
                baseUrl = value,
                providerId = detected,
                // 用户已经在改地址了，旧的报错立刻撤掉，不用等到下一次保存。
                baseUrlError = null,
                testMessage = null,
                testSucceeded = null,
            )
        }
    }

    fun onModelChange(value: String) {
        _uiState.update {
            it.copy(model = value, modelError = null, testMessage = null, testSucceeded = null)
        }
    }

    fun onThinkingChange(value: Boolean) {
        _uiState.update {
            it.copy(enableThinking = value, testMessage = null, testSucceeded = null)
        }
    }

    fun onApiKeyChange(value: String) {
        _uiState.update { it.copy(apiKeyInput = value, testMessage = null, testSucceeded = null) }
    }

    fun onTemperatureChange(value: Float) {
        _uiState.update {
            it.copy(temperature = value, testMessage = null, testSucceeded = null)
        }
    }

    fun setAutoPlayTts(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoPlayTts(enabled)
        }
    }

    fun save() {
        if (_uiState.value.saving) return
        viewModelScope.launch {
            val validationError = persistConfig()
            if (validationError != null) {
                _uiState.update { it.copy(error = validationError, notice = null) }
            } else {
                _uiState.update { it.copy(notice = "模型配置已保存", error = null) }
            }
        }
    }

    fun testConnection() {
        if (_uiState.value.testing) return
        viewModelScope.launch {
            // 先落盘再测试：测的就是接下来真正会用的那份配置。
            val validationError = persistConfig()
            if (validationError != null) {
                _uiState.update {
                    it.copy(
                        error = validationError,
                        testSucceeded = false,
                        testMessage = validationError,
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(testing = true, testMessage = null, testSucceeded = null, error = null)
            }
            try {
                val result = languageModel.checkConnection()
                val message = result.exceptionOrNull()?.message ?: "连接正常，模型回了个 ok"
                _uiState.update {
                    it.copy(
                        testing = false,
                        testSucceeded = result.isSuccess,
                        testMessage = message,
                        hasApiKey = settingsRepository.settings.value.hasApiKey,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        testing = false,
                        testSucceeded = false,
                        testMessage = e.message ?: "连接失败",
                    )
                }
            }
        }
    }

    fun requestClearApiKey() {
        _uiState.update { it.copy(showClearApiKeyConfirm = true) }
    }

    fun dismissClearApiKey() {
        _uiState.update { it.copy(showClearApiKeyConfirm = false) }
    }

    fun confirmClearApiKey() {
        viewModelScope.launch {
            settingsRepository.clearApiKey()
            _uiState.update {
                it.copy(
                    apiKeyInput = "",
                    hasApiKey = false,
                    keyHost = null,
                    showClearApiKeyConfirm = false,
                    testMessage = null,
                    testSucceeded = null,
                    notice = "API Key 已清除",
                )
            }
        }
    }

    fun requestClearChat() {
        _uiState.update { it.copy(showClearChatConfirm = true) }
    }

    fun dismissClearChat() {
        _uiState.update { it.copy(showClearChatConfirm = false) }
    }

    fun confirmClearChat() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(showClearChatConfirm = false, notice = "正在保存自动快照…")
            }
            val snapshot = autoSnapshotStore?.create(SnapshotReason.CLEAR_CHAT)
            conversationRepository.clearMessages()
            val suffix = when {
                snapshot?.isSuccess == true -> "，已自动保存快照"
                snapshot?.isFailure == true -> "，但自动快照没存下来"
                else -> ""
            }
            _uiState.update { it.copy(notice = "对话记录已清空$suffix") }
        }
    }

    fun requestClearMemory() {
        _uiState.update { it.copy(showClearMemoryConfirm = true) }
    }

    fun dismissClearMemory() {
        _uiState.update { it.copy(showClearMemoryConfirm = false) }
    }

    fun confirmClearMemory() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(showClearMemoryConfirm = false, notice = "正在保存自动快照…")
            }
            val snapshot = autoSnapshotStore?.create(SnapshotReason.CLEAR_MEMORY)
            memoryRepository.clearAll()
            intentionRepository?.clearAll()
            goalRepository?.clearAll()
            recollectionRepository?.clearAll()
            // 「她长成什么样」是从这些记忆里长出来的，一起清掉才不会人格和记忆对不上。
            personaRepository.clearGrowth()
            val suffix = when {
                snapshot?.isSuccess == true -> "，已自动保存快照"
                snapshot?.isFailure == true -> "，但自动快照没存下来"
                else -> ""
            }
            _uiState.update { it.copy(notice = "全部记忆已清空$suffix") }
        }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun setSkillEnabled(skillId: String, enabled: Boolean) {
        viewModelScope.launch {
            skillSettingsRepository.setSkillEnabled(skillId, enabled)
        }
    }

    fun requestClearAudit() {
        _uiState.update { it.copy(showClearAuditConfirm = true) }
    }

    fun dismissClearAudit() {
        _uiState.update { it.copy(showClearAuditConfirm = false) }
    }

    fun confirmClearAudit() {
        viewModelScope.launch {
            auditRepository.clear()
            _uiState.update { it.copy(showClearAuditConfirm = false, notice = "技能审计已清空") }
        }
    }

    /** 校验失败时返回错误文案，并把错误落到对应字段上；成功返回 null。 */
    private suspend fun persistConfig(): String? {
        val current = _uiState.value
        val baseUrl = current.baseUrl.trim()
        val model = current.model.trim()

        val baseUrlError = ModelCatalog.validateBaseUrl(baseUrl)
        val modelError = if (model.isBlank()) "模型名称不能为空" else null
        if (baseUrlError != null || modelError != null) {
            _uiState.update {
                it.copy(
                    baseUrlError = baseUrlError,
                    modelError = modelError,
                    testMessage = null,
                    testSucceeded = null,
                )
            }
            return baseUrlError ?: modelError
        }

        _uiState.update {
            it.copy(saving = true, baseUrlError = null, modelError = null, error = null, notice = null)
        }
        return try {
            settingsRepository.updateConfig(
                baseUrl = baseUrl,
                model = model,
                temperature = current.temperature,
                enableThinking = current.enableThinking,
            )
            if (current.apiKeyInput.isNotBlank()) {
                settingsRepository.saveApiKey(current.apiKeyInput)
            }
            val saved = settingsRepository.settings.value
            _uiState.update {
                it.copy(
                    saving = false,
                    apiKeyInput = "",
                    hasApiKey = saved.hasApiKey,
                    keyHost = saved.keyHost,
                    savedBaseUrl = saved.baseUrl,
                    savedModel = saved.model,
                    savedTemperature = saved.temperature,
                    savedThinking = saved.enableThinking,
                )
            }
            null
        } catch (e: Exception) {
            _uiState.update { it.copy(saving = false) }
            e.message ?: "保存失败"
        }
    }

    private companion object {
        const val SKILL_NOTIFICATION = "notification_brief"
        const val SKILL_OBSERVATION = "life_observation"
    }
}
