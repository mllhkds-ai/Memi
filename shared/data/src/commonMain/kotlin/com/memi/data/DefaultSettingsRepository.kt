package com.memi.data

import com.memi.domain.model.AppSettings
import com.memi.domain.model.ModelCatalog
import com.memi.domain.repository.SettingsRepository
import com.memi.platform.KeyValueStore
import com.memi.platform.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DefaultSettingsRepository(
    private val keyValueStore: KeyValueStore,
    private val secureStorage: SecureStorage,
) : SettingsRepository {

    private val _settings = MutableStateFlow(load())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override suspend fun updateConfig(
        baseUrl: String,
        model: String,
        temperature: Float,
        enableThinking: Boolean,
    ) {
        val normalizedUrl = baseUrl.trim().removeSuffix("/")
        keyValueStore.putString(KEY_BASE_URL, normalizedUrl)
        keyValueStore.putString(KEY_MODEL, model.trim())
        keyValueStore.putString(KEY_TEMPERATURE, temperature.toString())
        keyValueStore.putString(KEY_ENABLE_THINKING, enableThinking.toString())
        _settings.value = _settings.value.copy(
            baseUrl = normalizedUrl,
            model = model.trim(),
            temperature = temperature,
            enableThinking = enableThinking,
        )
    }

    override suspend fun saveApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val host = ModelCatalog.hostOf(_settings.value.baseUrl)
        secureStorage.put(KEY_API_KEY, trimmed)
        if (host != null) {
            secureStorage.put(KEY_API_KEY_HOST, host)
        } else {
            secureStorage.remove(KEY_API_KEY_HOST)
        }
        _settings.value = _settings.value.copy(
            hasApiKey = trimmed.isNotBlank(),
            keyHost = host,
        )
    }

    override suspend fun clearApiKey() {
        secureStorage.remove(KEY_API_KEY)
        secureStorage.remove(KEY_API_KEY_HOST)
        _settings.value = _settings.value.copy(hasApiKey = false, keyHost = null)
    }

    override suspend fun apiKey(): String? = secureStorage.get(KEY_API_KEY)?.takeIf { it.isNotBlank() }

    override suspend fun apiKeyForHost(host: String?): String? {
        val key = apiKey() ?: return null
        val savedHost = secureStorage.get(KEY_API_KEY_HOST)?.takeIf { it.isNotBlank() }

        // 老版本只存了 Key 没存主机：首次使用时按当前地址补上绑定，保持可用。
        if (savedHost == null) {
            if (host != null) secureStorage.put(KEY_API_KEY_HOST, host)
            _settings.value = _settings.value.copy(keyHost = host)
            return key
        }
        if (host == null) return null
        return if (savedHost.equals(host, ignoreCase = true)) key else null
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        keyValueStore.putString(KEY_ONBOARDING_COMPLETED, completed.toString())
        _settings.value = _settings.value.copy(onboardingCompleted = completed)
    }

    override suspend fun setAutoPlayTts(enabled: Boolean) {
        keyValueStore.putString(KEY_AUTO_PLAY_TTS, enabled.toString())
        _settings.value = _settings.value.copy(autoPlayTts = enabled)
    }

    private fun load(): AppSettings {
        val storedBaseUrl = keyValueStore.getString(KEY_BASE_URL)
        val storedModel = keyValueStore.getString(KEY_MODEL)

        // 老版本的默认值已经过时（地址带 /v1），只在"仍是旧默认值"时迁移。
        val baseUrl = when {
            storedBaseUrl.isNullOrBlank() -> AppSettings.DEFAULT_BASE_URL
            storedBaseUrl.trimEnd('/') == LEGACY_BASE_URL -> AppSettings.DEFAULT_BASE_URL
            else -> storedBaseUrl
        }
        // 模型名可能是旧预设里已经下线的名字（用户点过胶囊就不会自己改），换成同档位的当前模型。
        val model = when {
            storedModel.isNullOrBlank() -> AppSettings.DEFAULT_MODEL
            else -> ModelCatalog.replacementFor(storedModel) ?: storedModel
        }
        if (baseUrl != storedBaseUrl) keyValueStore.putString(KEY_BASE_URL, baseUrl)
        if (model != storedModel) keyValueStore.putString(KEY_MODEL, model)

        val temperature = keyValueStore.getString(KEY_TEMPERATURE)?.toFloatOrNull() ?: 0.8f
        val enableThinking = keyValueStore.getString(KEY_ENABLE_THINKING)?.toBooleanStrictOrNull() ?: false
        val onboardingCompleted = keyValueStore.getString(KEY_ONBOARDING_COMPLETED)
            ?.toBooleanStrictOrNull() ?: false
        val autoPlayTts = keyValueStore.getString(KEY_AUTO_PLAY_TTS)
            ?.toBooleanStrictOrNull() ?: false
        val key = secureStorage.get(KEY_API_KEY)?.takeIf { it.isNotBlank() }
        val keyHost = if (key != null) {
            secureStorage.get(KEY_API_KEY_HOST)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return AppSettings(
            baseUrl = baseUrl,
            model = model,
            temperature = temperature,
            hasApiKey = key != null,
            enableThinking = enableThinking,
            keyHost = keyHost,
            onboardingCompleted = onboardingCompleted,
            autoPlayTts = autoPlayTts,
        )
    }

    private companion object {
        const val KEY_BASE_URL = "llm.base_url"
        const val KEY_MODEL = "llm.model"
        const val KEY_TEMPERATURE = "llm.temperature"
        const val KEY_ENABLE_THINKING = "llm.enable_thinking"
        const val KEY_API_KEY = "llm.api_key"
        const val KEY_API_KEY_HOST = "llm.api_key_host"
        const val KEY_ONBOARDING_COMPLETED = "app.onboarding_completed"
        const val KEY_AUTO_PLAY_TTS = "tts.auto_play"

        const val LEGACY_BASE_URL = "https://api.deepseek.com/v1"
    }
}
