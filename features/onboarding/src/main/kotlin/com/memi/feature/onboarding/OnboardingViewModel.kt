package com.memi.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PersonaPresets
import com.memi.domain.model.PetAvatars
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.skill.SkillManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class OnboardingStep {
    PET_SETUP,
    FEATURES,
    PERMISSIONS,
}

/** 可微调的宠物脾气；顺序即界面上的顺序。 */
enum class PetTrait(
    val label: String,
    val hint: String,
) {
    LIVELINESS("活泼", "话多一点，节奏快一点"),
    CLINGINESS("粘人", "想多陪你一会儿"),
    TSUNDERE("傲娇", "嘴上嫌弃，心里记着"),
    CURIOSITY("好奇", "想多知道一点你的事"),
    PROTECTIVENESS("护主", "下意识护着你"),
}

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.PET_SETUP,
    val draft: PersonaDraft = PersonaDraft(),
    val skills: List<SkillManifest> = emptyList(),
    val nameError: String? = null,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val progress: Int
        get() = step.ordinal

    val isLastStep: Boolean
        get() = step == OnboardingStep.PERMISSIONS
}

class OnboardingViewModel(
    private val personaRepository: PersonaRepository,
    private val settingsRepository: SettingsRepository,
    private val allSkills: List<SkillManifest>,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState(skills = allSkills))
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun onNameChange(value: String) {
        // 按输入字符截断，避免昵称过长把对话区/通知标题挤变形。
        val limited = value.take(PersonaDraft.MAX_NAME_LENGTH)
        _uiState.update {
            it.copy(
                draft = it.draft.copy(name = limited),
                nameError = null,
                error = null,
            )
        }
    }

    fun onAvatarSelect(avatarId: String) {
        val option = PetAvatars.byId(avatarId)
        _uiState.update {
            it.copy(
                draft = it.draft.copy(avatarId = option.id, customAvatarPath = null),
                error = null,
            )
        }
    }

    fun onCustomAvatarSelected(path: String) {
        val normalized = path.trim()
        if (normalized.isEmpty()) return
        _uiState.update {
            it.copy(
                draft = it.draft.copy(
                    avatarId = PetAvatars.CUSTOM_ID,
                    customAvatarPath = normalized,
                ),
                error = null,
            )
        }
    }

    fun onPresetSelect(presetId: String) {
        val preset = PersonaPresets.byId(presetId)
        _uiState.update {
            it.copy(
                draft = it.draft.copy(
                    presetId = preset.id,
                    petTraits = preset.petTraits,
                    traitsAdjusted = false,
                ),
                error = null,
            )
        }
    }

    fun onTraitChange(trait: PetTrait, value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        _uiState.update { state ->
            val traits = when (trait) {
                PetTrait.LIVELINESS -> state.draft.effectiveTraits.copy(liveliness = clamped)
                PetTrait.CLINGINESS -> state.draft.effectiveTraits.copy(clinginess = clamped)
                PetTrait.TSUNDERE -> state.draft.effectiveTraits.copy(tsundere = clamped)
                PetTrait.CURIOSITY -> state.draft.effectiveTraits.copy(curiosity = clamped)
                PetTrait.PROTECTIVENESS -> state.draft.effectiveTraits.copy(protectiveness = clamped)
            }
            state.copy(
                draft = state.draft.copy(petTraits = traits, traitsAdjusted = true),
                error = null,
            )
        }
    }

    fun resetTraits() {
        _uiState.update {
            it.copy(
                draft = it.draft.copy(
                    petTraits = it.draft.preset.petTraits,
                    traitsAdjusted = false,
                ),
                error = null,
            )
        }
    }

    fun next() {
        val state = _uiState.value
        if (state.saving) return
        if (state.step == OnboardingStep.PET_SETUP && state.draft.name.trim().isEmpty()) {
            _uiState.update { it.copy(nameError = "先给她起个名字吧") }
            return
        }
        val next = OnboardingStep.entries.getOrNull(state.step.ordinal + 1) ?: return
        _uiState.update { it.copy(step = next, nameError = null, error = null) }
    }

    fun back() {
        val state = _uiState.value
        if (state.saving) return
        val previous = OnboardingStep.entries.getOrNull(state.step.ordinal - 1) ?: return
        _uiState.update { it.copy(step = previous, nameError = null, error = null) }
    }

    /**
     * 跳过只结束引导：
     * - 用户没改任何设定时，不写人格，老用户升级后不会因为点"跳过"把长出来的人格重置成预设；
     * - 用户已经改过昵称/头像/性格时，保留这些明确选择，只跳过剩下的步骤和权限。
     */
    fun skip() {
        complete(applyPersona = hasDraftChanges())
    }

    fun finish() {
        val state = _uiState.value
        if (state.step == OnboardingStep.PET_SETUP && state.draft.name.trim().isEmpty()) {
            _uiState.update { it.copy(nameError = "先给她起个名字吧") }
            return
        }
        // 没改任何设定就点完成，不重写人格；老用户的慢变量不会被默认值覆盖。
        complete(applyPersona = hasDraftChanges())
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun hasDraftChanges(): Boolean = _uiState.value.draft != PersonaDraft()

    private fun complete(applyPersona: Boolean) {
        if (_uiState.value.saving) return
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true, error = null, nameError = null) }
            try {
                if (applyPersona) {
                    // 以已存在的人格为底：只覆盖用户在这一页明确选择的部分，
                    // 价值观、边界、版本号等慢变量不因为重看引导被重置。
                    val base = personaRepository.core()
                    personaRepository.saveCore(_uiState.value.draft.buildCore(base))
                }
                settingsRepository.setOnboardingCompleted(true)
                // 成功后由根布局观察 SettingsRepository 自动进入主界面。
                // saving 保持 true，避免切换动画期间重复提交。
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        saving = false,
                        error = "保存失败：${e.message ?: "再试一次？"}",
                    )
                }
            }
        }
    }
}
