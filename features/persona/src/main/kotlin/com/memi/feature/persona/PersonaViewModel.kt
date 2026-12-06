package com.memi.feature.persona

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.PersonaGrowthRecord
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.ui.util.daysTogether
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PersonaUiState(
    val persona: PersonaCore = DefaultPersona.create(),
    val dynamic: DynamicState = DynamicState(),
    /** 她自己长出来的那一点点，和出厂人格分开显示。 */
    val growth: PersonaGrowth = PersonaGrowth.default(),
    val growthHistory: List<PersonaGrowthRecord> = emptyList(),
    val memoryCount: Int = 0,
    val daysTogether: Int = 1,
    val loading: Boolean = true,
) {
    /** 她变了多少：绝对值最大的那个刻度，用来在页面上说一句话。 */
    val dominantShift: Pair<com.memi.domain.model.GrowthDial, Float>?
        get() = growth.dominantShift()
}

class PersonaViewModel(
    private val personaRepository: PersonaRepository,
    private val memoryRepository: MemoryRepository,
    private val conversationRepository: ConversationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PersonaUiState())
    val uiState: StateFlow<PersonaUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            personaRepository.observeCore().collect { persona ->
                _uiState.update { it.copy(persona = persona, loading = false) }
            }
        }
        viewModelScope.launch {
            personaRepository.observeState().collect { state ->
                _uiState.update { it.copy(dynamic = state) }
            }
        }
        viewModelScope.launch {
            personaRepository.observeGrowth().collect { growth ->
                _uiState.update { it.copy(growth = growth) }
            }
        }
        viewModelScope.launch {
            personaRepository.observeGrowthHistory(HISTORY_LIMIT).collect { history ->
                _uiState.update { it.copy(growthHistory = history) }
            }
        }
        viewModelScope.launch {
            memoryRepository.observeAll().collect { memories ->
                _uiState.update { it.copy(memoryCount = memories.size) }
            }
        }
        viewModelScope.launch {
            val first = conversationRepository.firstSessionAt()
            if (first != null) {
                _uiState.update { it.copy(daysTogether = daysTogether(first)) }
            }
        }
    }

    private companion object {
        const val HISTORY_LIMIT = 8
    }
}
