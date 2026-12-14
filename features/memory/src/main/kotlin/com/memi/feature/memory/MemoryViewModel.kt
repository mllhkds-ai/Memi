package com.memi.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.agent.memory.MemoryMaintenance
import com.memi.agent.recollection.RecollectionWriter
import com.memi.agent.goal.GoalSanitizer
import com.memi.domain.agent.AgentFacade
import com.memi.domain.model.Goal
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PetAvatars
import com.memi.domain.model.Recollection
import com.memi.domain.model.userFacingContent
import com.memi.domain.text.TextSignals
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.VectorIndexStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 同一个「记忆」页里的三个视角，对应三种不同的记忆抽象层次。 */
enum class MemoryTab(val label: String) {
    UNDERSTAND("懂你"),
    EXPERIENCE("一起经历"),
    DETAIL("记得的事"),
}

data class MemoryUiState(
    val tab: MemoryTab = MemoryTab.UNDERSTAND,
    val personaName: String = PersonaDraft.DEFAULT_NAME,
    val personaAvatarId: String = PetAvatars.DEFAULT_ID,
    val personaAvatarPath: String? = null,
    val memories: List<MemoryItem> = emptyList(),
    val intentions: List<IntentionProfile> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val recollections: List<Recollection> = emptyList(),
    val query: String = "",
    val selectedLayer: MemoryLayer? = null,
    val isConsolidating: Boolean = false,
    val isRecalling: Boolean = false,
    val pendingDelete: MemoryItem? = null,
    /** 正在改的那条；null 表示没有在编辑。 */
    val editing: MemoryItem? = null,
    val editText: String = "",
    val showClearConfirm: Boolean = false,
    val vectorStatus: VectorIndexStatus = VectorIndexStatus(),
    val notice: String? = null,
    val error: String? = null,
) {
    val filtered: List<MemoryItem>
        get() {
            val key = query.trim()
            return memories.filter { item ->
                (selectedLayer == null || item.layer == selectedLayer) &&
                    (key.isEmpty() ||
                        item.content.contains(key, ignoreCase = true) ||
                        item.keywords.any { it.contains(key, ignoreCase = true) })
            }
        }

    val summaryCount: Int get() = memories.count { it.layer == MemoryLayer.SHORT_TERM }
    val semanticCount: Int get() = memories.count { it.layer == MemoryLayer.SEMANTIC }
    val eventCount: Int get() = memories.count { it.layer == MemoryLayer.EPISODIC }

    /**
     * 「最近的你」：她自己在心里写的那一段。
     *
     * 这是后台整理的产出，也是「她真的在记」最直接的证据——比起一串条目，
     * 一段像人写的印象更能让人相信对面记得住自己。
     */
    val recentImpression: MemoryItem?
        get() = memories
            .filter { it.category == MemoryCategory.SUMMARY && it.status == MemoryStatus.ACTIVE }
            .maxByOrNull { it.lastSeenAt }
}

class MemoryViewModel(
    private val memoryRepository: MemoryRepository,
    private val conversationRepository: ConversationRepository,
    private val agentFacade: AgentFacade,
    private val vectorIndex: MemoryVectorIndex,
    private val intentionRepository: IntentionRepository? = null,
    private val goalRepository: GoalRepository? = null,
    private val recollectionRepository: RecollectionRepository? = null,
    private val recollectionWriter: RecollectionWriter? = null,
    private val personaRepository: PersonaRepository? = null,
    private val maintenance: MemoryMaintenance? = null,
    /** 旧版把计时器请求误记成目标；进入记忆页时顺手把历史脏数据归档。 */
    private val goalSanitizer: GoalSanitizer? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemoryUiState())
    val uiState: StateFlow<MemoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val cleaned = runCatching { goalSanitizer?.sweep() }.getOrNull() ?: 0
            if (cleaned > 0) {
                _uiState.update {
                    it.copy(notice = "把 $cleaned 条过期的提醒从待办里收走了")
                }
            }
        }
        viewModelScope.launch {
            personaRepository?.observeCore()?.collect { persona ->
                _uiState.update {
                    it.copy(
                        personaName = persona.name,
                        personaAvatarId = persona.avatarId,
                        personaAvatarPath = persona.avatarImagePath,
                    )
                }
            }
        }
        viewModelScope.launch {
            memoryRepository.observeAll().collect { all ->
                // 自传层由「一起经历」承载，这里不再重复列一遍。
                _uiState.update { it.copy(memories = all.filter { item -> item.layer != MemoryLayer.AUTOBIOGRAPHICAL }) }
            }
        }
        viewModelScope.launch {
            intentionRepository?.observeAll()?.collect { all ->
                _uiState.update { state ->
                    state.copy(
                        intentions = all
                            .filter { it.status == IntentionStatus.ACTIVE || it.status == IntentionStatus.STALE }
                            .sortedByDescending { it.confidence },
                    )
                }
            }
        }
        viewModelScope.launch {
            goalRepository?.observeOpen()?.collect { open ->
                _uiState.update { it.copy(goals = open) }
            }
        }
        viewModelScope.launch {
            recollectionRepository?.observeAll()?.collect { all ->
                _uiState.update { it.copy(recollections = all) }
            }
        }
        viewModelScope.launch {
            vectorIndex.status.collect { status ->
                _uiState.update { it.copy(vectorStatus = status) }
            }
        }
    }

    fun selectTab(tab: MemoryTab) {
        _uiState.update { it.copy(tab = tab) }
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
    }

    fun selectLayer(layer: MemoryLayer?) {
        _uiState.update { it.copy(selectedLayer = if (it.selectedLayer == layer) null else layer) }
    }

    fun consolidate() {
        if (_uiState.value.isConsolidating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isConsolidating = true, notice = null, error = null) }
            try {
                val report = maintenance?.run(force = true)
                if (report == null) {
                    val session = conversationRepository.latestSession()
                    if (session == null) {
                        _uiState.update { it.copy(isConsolidating = false, notice = "等我们聊过几句，再让我想想") }
                        return@launch
                    }
                    agentFacade.consolidate(session.id)
                    val name = _uiState.value.personaName
                    _uiState.update {
                        it.copy(isConsolidating = false, notice = "${name}想了会儿，把这段日子收好了")
                    }
                    return@launch
                }
                val name = _uiState.value.personaName
                val message = when {
                    report.summarizedMessages == 0 -> "最近没有什么新的，${name}还在想着之前的事"
                    report.newMemories > 0 -> "${name}想起来了，又记住几件关于你的事"
                    report.reinforcedMemories > 0 -> "${name}把你又提到的那几件，记得更牢了"
                    else -> "${name}把这段日子又过了一遍"
                }
                _uiState.update { it.copy(isConsolidating = false, notice = message) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isConsolidating = false, error = e.message ?: "刚才没想成，等会儿再试")
                }
            }
        }
    }

    /** 把最近还没回忆过的对话，重新读成一段经历。 */
    fun generateRecollection() {
        val writer = recollectionWriter ?: return
        if (_uiState.value.isRecalling) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRecalling = true, notice = null, error = null) }
            runCatching { writer.generate(force = true) }
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            isRecalling = false,
                            notice = if (result != null) {
                                "整理好了一段，收在「一起经历」里了"
                            } else {
                                "这段时间还没有新的话，等我们多聊几句再整理"
                            },
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(isRecalling = false, error = error.message ?: "整理失败，稍后再试")
                    }
                }
        }
    }

    fun requestDelete(item: MemoryItem) {
        _uiState.update { it.copy(pendingDelete = item) }
    }

    fun dismissDelete() {
        _uiState.update { it.copy(pendingDelete = null) }
    }

    /**
     * 用户说「记错了」时，要能直接改，而不是只能删掉重聊。
     *
     * 编辑框里放的是她写给用户看的第二人称版本（「你喜欢…」），存回去时再转回库里的
     * 第三人称约定，否则下次整理抽取出「用户喜欢…」会因为写法不同另起一条。
     */
    fun startEdit(item: MemoryItem) {
        _uiState.update { it.copy(editing = item, editText = item.userFacingContent()) }
    }

    fun onEditChange(value: String) {
        _uiState.update { it.copy(editText = value) }
    }

    fun dismissEdit() {
        _uiState.update { it.copy(editing = null, editText = "") }
    }

    fun confirmEdit() {
        val item = _uiState.value.editing ?: return
        val text = _uiState.value.editText.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                memoryRepository.update(
                    item.copy(
                        content = toStoredForm(text),
                        keywords = TextSignals.bigrams(text).take(16),
                        // 刚被用户亲口确认过：时间前推，已经模糊的也重新变清楚。
                        lastSeenAt = System.currentTimeMillis(),
                        status = MemoryStatus.ACTIVE,
                    ),
                )
            }.onSuccess {
                val name = _uiState.value.personaName
                _uiState.update {
                    it.copy(editing = null, editText = "", notice = "改好了，${name}会按你说的记")
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(editing = null, editText = "", error = error.message ?: "这条没改成，再试一次？")
                }
            }
        }
    }

    /** 展示用第二人称 → 落库用第三人称。只转开头那一个字，避免把「你们」也改掉。 */
    private fun toStoredForm(text: String): String = text.replaceFirst(Regex("^你"), "用户")

    fun confirmDelete() {
        val item = _uiState.value.pendingDelete ?: return
        viewModelScope.launch {
            memoryRepository.delete(item.id)
            _uiState.update { it.copy(pendingDelete = null, notice = "这条记忆已经删掉了") }
        }
    }

    fun requestClearAll() {
        _uiState.update { it.copy(showClearConfirm = true) }
    }

    fun dismissClearAll() {
        _uiState.update { it.copy(showClearConfirm = false) }
    }

    fun confirmClearAll() {
        viewModelScope.launch {
            memoryRepository.clearAll()
            intentionRepository?.clearAll()
            goalRepository?.clearAll()
            recollectionRepository?.clearAll()
            // 成长是从这些记忆里长出来的，一起清掉，免得她的变化没有依据。
            personaRepository?.clearGrowth()
            _uiState.update { it.copy(showClearConfirm = false, notice = "记忆已经清空") }
        }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }
}
