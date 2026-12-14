package com.memi.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PetAvatars
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.ui.util.daysTogether
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 侧边栏顶部的"生命体征"：她此刻的样子，以及你们一起走了多久。 */
data class MemiShellUiState(
    val name: String = PersonaDraft.DEFAULT_NAME,
    val avatarId: String = PetAvatars.DEFAULT_ID,
    val avatarImagePath: String? = null,
    val mood: Mood = Mood.CALM,
    val stage: GrowthStage = GrowthStage.SEEDLING,
    val intimacy: Int = 0,
    val daysTogether: Int = 0,
    val onboardingCompleted: Boolean = false,
)

class MemiShellViewModel(
    personaRepository: PersonaRepository,
    private val conversationRepository: ConversationRepository,
    settingsRepository: SettingsRepository,
    localDataEvents: LocalDataEvents? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemiShellUiState())
    val uiState: StateFlow<MemiShellUiState> = _uiState.asStateFlow()

    init {
        // 同步读一次已落盘的配置，避免首帧先闪一下引导页再切回主界面。
        // SettingsRepository.settings 在构造时已经从本地加载完毕。
        val settings = settingsRepository.settings.value
        _uiState.value = _uiState.value.copy(onboardingCompleted = settings.onboardingCompleted)

        viewModelScope.launch {
            personaRepository.observeCore().collect { core ->
                _uiState.update {
                    it.copy(
                        name = core.name,
                        avatarId = core.avatarId,
                        avatarImagePath = core.avatarImagePath,
                    )
                }
            }
        }
        viewModelScope.launch {
            personaRepository.observeState().collect { state ->
                _uiState.update {
                    it.copy(
                        mood = state.mood,
                        stage = state.growthStage,
                        intimacy = state.intimacy,
                    )
                }
            }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { current ->
                _uiState.update { it.copy(onboardingCompleted = current.onboardingCompleted) }
            }
        }
        refreshDaysTogether()
        // 恢复后 conversation 表被整体替换，"相伴天数"这类派生值要重算一次。
        viewModelScope.launch {
            localDataEvents?.dataRestored?.collect { refreshDaysTogether() }
        }
    }

    private fun refreshDaysTogether() {
        viewModelScope.launch {
            val first = runCatching { conversationRepository.firstSessionAt() }.getOrNull()
            _uiState.update { it.copy(daysTogether = first?.let { daysTogether(it) } ?: 0) }
        }
    }
}
