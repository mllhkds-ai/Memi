@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.memi.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.memi.domain.agent.AgentEvent
import com.memi.domain.agent.AgentFacade
import com.memi.agent.card.ActionCardFactory
import com.memi.agent.card.ActionCardService
import com.memi.domain.agent.AgentPhase
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.memory.MemoryMaintenanceScheduler
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Ids
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageRole
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.ModelCatalog
import com.memi.domain.model.OutgoingImage
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.Mood
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.speechDelivery
import com.memi.domain.speech.AudioPlayer
import com.memi.domain.speech.AudioRecorder
import com.memi.domain.speech.SpeechChunker
import com.memi.domain.speech.SpeechPrefetcher
import com.memi.domain.speech.SpeechToText
import com.memi.domain.speech.TextToSpeech
import com.memi.domain.speech.TtsCache
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/** 本轮已经说完、还没落库的气泡。落库后由消息流接管，这里只负责不闪。 */
data class StreamingBubble(val index: Int, val text: String)

/** 对话输入区当前主形态：文字输入 ↔ 按住说话。两种形态共享同一份草稿与待发图片。 */
enum class ChatInputMode {
    TEXT,
    VOICE,
}

/** 语音松手时的意图，对齐微信"松手发送 / 上滑左取消 / 上滑右转文字"的交互模型。 */
enum class VoiceReleaseAction {
    SEND,
    CONVERT_TO_TEXT,
    CANCEL,
}

data class ChatUiState(
    val personaName: String = com.memi.domain.model.PersonaDraft.DEFAULT_NAME,
    val personaAvatarId: String = com.memi.domain.model.PetAvatars.DEFAULT_ID,
    val personaAvatarPath: String? = null,
    val speechRate: Float = 1f,
    val speechPitch: Float = 1f,
    val mood: Mood = Mood.CALM,
    val growthStage: GrowthStage = GrowthStage.SEEDLING,
    val intimacy: Int = 0,
    val hasApiKey: Boolean = false,
    val autoPlayTts: Boolean = false,
    /** 当前模型能不能读图；预设里没标过的模型按"能"处理，真不行让服务端报错再说。 */
    val canSendImages: Boolean = true,
    val modelName: String = "",
    val isImportingImage: Boolean = false,
    /** 已经选好、还没发出去的图。发图前还能继续打字，配文和图片一起发。 */
    val pendingImage: MessageBlock.Image? = null,
    val sessionId: String? = null,
    val firstChatAt: Long? = null,
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isResponding: Boolean = false,
    val phase: AgentPhase? = null,
    /** 正在生成的那一条。 */
    val streamingText: String = "",
    /** 正在生成的是第几条。 */
    val streamingIndex: Int = 0,
    /** 这一轮已经说完、但还没落库的气泡；落库后会从消息流里重新出现。 */
    val streamingBubbles: List<StreamingBubble> = emptyList(),
    val recalledCount: Int = 0,
    val activeSkillName: String? = null,
    val lastSkillName: String? = null,
    val isConfirmingCalendar: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val inputMode: ChatInputMode = ChatInputMode.TEXT,
    val isRecording: Boolean = false,
    val voiceAmplitude: Float = 0f,
    val isTranscribing: Boolean = false,
    /** true 表示识别结果将回填进文本输入框，而不是直接发出。 */
    val isTranscribingToInput: Boolean = false,
    /** 输入区就近提示（例如说话太短、未录到声音），不推挤顶部列表。 */
    val inputHint: String? = null,
    /** 每次递增用于请求文本框聚焦（切回文本或转文字完成时）。 */
    val focusInputTick: Int = 0,
    val speakingMessageId: String? = null,
    val proactiveSuggestion: ProactiveSuggestion? = null,
    /** 「事件」页要看全部待处理的主动建议；页头横幅仍然只展示最新一条。 */
    val proactiveSuggestions: List<ProactiveSuggestion> = emptyList(),
    /**
     * 正在浮窗里展示的那张卡。
     *
     * 卡片不再画在对话流里：技能触发时它浮在列表底部，用户处理完（或关掉）才落进「事件」箱。
     * 这里存的是消息 id，浮窗每帧都从消息里取最新状态——确认之后它能就地变成"写好了"。
     */
    val focusedCardId: String? = null,) {
    val lastAssistantId: String?
        get() = messages.lastOrNull {
            it.role == MessageRole.ASSISTANT && MessageProjection.isSpeakable(it)
        }?.id
}

class ChatViewModel(
    private val conversationRepository: ConversationRepository,
    private val personaRepository: PersonaRepository,
    private val settingsRepository: SettingsRepository,
    private val agentFacade: AgentFacade,
    private val speechToText: SpeechToText? = null,
    private val textToSpeech: TextToSpeech? = null,
    private val audioRecorder: AudioRecorder? = null,
    private val audioPlayer: AudioPlayer? = null,
    private val ttsCache: TtsCache? = null,
    private val proactiveRepository: ProactiveRepository? = null,
    private val goalRepository: GoalRepository? = null,
    private val imageStore: ChatImageStore? = null,
    /** 卡片状态机与动作执行都在这里，聊天页只管转发和 UI 状态。 */
    private val cardService: ActionCardService? = null,
    private val localDataEvents: LocalDataEvents? = null,
    /**
     * 记忆整理不再挂在聊天的关键路径上：这里只负责「又有新内容了」打个招呼，
     * 真正的整理发生在用户看不见的时候（停手一段时间、退到后台、下次启动补跑）。
     */
    private val maintenanceScheduler: MemoryMaintenanceScheduler = MemoryMaintenanceScheduler.Noop,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var sendJob: Job? = null
    private var speechJob: Job? = null
    private var timerWatchJob: Job? = null
    private var recordingLimitJob: Job? = null

    /** 待发送的图（含 dataUrl）。UI 只需要 block，dataUrl 留在内存里。 */
    private var pendingImagePayload: OutgoingImage? = null
    /** 这一轮录音按下的时刻；用来判断是不是手滑点了一下。 */
    private var voiceStartedAt: Long = 0L
    private val speechQueue = mutableListOf<ChatMessage>()

    /**
     * 播报预取：边生成边合成，落地时音频已经在手上。
     *
     * 带磁盘缓存：播过的段落盘，重播同一条（哪怕是几天后再点）直接读文件，不再走网络。
     */
    private val speechPrefetcher: SpeechPrefetcher? by lazy {
        textToSpeech?.let { SpeechPrefetcher(it, viewModelScope, cache = ttsCache) }
    }

    init {
        // 从其他应用分享过来的文本：只预填，等用户自己按发送。
        viewModelScope.launch {
            SharedTextBus.text.collect { shared ->
                if (shared.isNullOrBlank()) return@collect
                val name = currentPersonaName()
                _uiState.update {
                    it.copy(
                        input = shared.take(MAX_INPUT_LENGTH),
                        inputMode = ChatInputMode.TEXT,
                        inputHint = "从别处分享过来的，点发送让${name}记住",
                        focusInputTick = it.focusInputTick + 1,
                    )
                }
                SharedTextBus.consume()
            }
        }

        // 单流对话：永远接续同一条时间线，不再"新建对话"。
        viewModelScope.launch {
            val session = conversationRepository.latestSession()
                ?: conversationRepository.createSession(
                    ongoingTitle(),
                    System.currentTimeMillis(),
                )
            val firstAt = runCatching { conversationRepository.firstSessionAt() }.getOrNull()
            _uiState.update { it.copy(sessionId = session.id, firstChatAt = firstAt ?: session.createdAt) }
            maintenanceScheduler.nudge(session.id)
            // 冷启动时把还活着的待确认卡浮出来一次：它需要用户点头，藏在事件页里等于没提醒。
            restoreCards(session.id)
            watchTimerCards()
        }

        // 一条持续的时间线：历史会话的消息也接在同一条对话流里。
        viewModelScope.launch {
            conversationRepository.observeAllMessages().collect { messages ->
                _uiState.update { it.copy(messages = messages) }
            }
        }

        viewModelScope.launch {
            personaRepository.observeCore().collect { persona ->
                val delivery = persona.speechDelivery()
                _uiState.update {
                    it.copy(
                        personaName = persona.name,
                        personaAvatarId = persona.avatarId,
                        personaAvatarPath = persona.avatarImagePath,
                        speechRate = delivery.rate,
                        speechPitch = delivery.pitch,
                    )
                }
            }
        }

        viewModelScope.launch {
            personaRepository.observeState().collect { state ->
                _uiState.update {
                    it.copy(
                        mood = state.mood,
                        intimacy = state.intimacy,
                        growthStage = state.growthStage,
                    )
                }
            }
        }

        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val wasAutoPlay = _uiState.value.autoPlayTts
                _uiState.update {
                    it.copy(
                        hasApiKey = settings.hasApiKey,
                        autoPlayTts = settings.autoPlayTts,
                        modelName = settings.model,
                        canSendImages = ModelCatalog.canSendImages(settings.model),
                    )
                }
                // 在设置里关掉自动朗读时，立即停掉当前正在读的那条。
                if (wasAutoPlay && !settings.autoPlayTts) stopSpeaking()
            }
        }

        viewModelScope.launch {
            proactiveRepository?.observeVisible()?.collect { suggestions ->
                _uiState.update {
                    it.copy(
                        proactiveSuggestions = suggestions,
                        proactiveSuggestion = suggestions.firstOrNull(),
                    )
                }
            }
        }

        viewModelScope.launch {
            audioRecorder?.amplitude?.collect { level ->
                if (_uiState.value.isRecording) {
                    _uiState.update { it.copy(voiceAmplitude = level) }
                }
            }
        }

        // 备份恢复前：停掉正在生成的回复和朗读，别让它们把消息写进正在清空的库。
        viewModelScope.launch {
            localDataEvents?.restoreStarting?.collect {
                sendJob?.cancel()
                sendJob = null
                stopSpeaking()
                pendingImagePayload = null
                _uiState.update {
                    it.copy(
                        input = "",
                        pendingImage = null,
                        isResponding = false,
                        phase = null,
                        streamingText = "",
                        streamingBubbles = emptyList(),
                        focusedCardId = null,
                        isConfirmingCalendar = false,
                        error = null,
                        notice = "正在恢复备份…",
                    )
                }
            }
        }

        // 恢复完成：旧的 sessionId 已经不在库里了，重新绑定到备份里的最近会话。
        viewModelScope.launch {
            localDataEvents?.dataRestored?.collect { rebindAfterRestore() }
        }
    }

    private suspend fun rebindAfterRestore() {
        val session = conversationRepository.latestSession()
            ?: conversationRepository.createSession(
                ongoingTitle(),
                System.currentTimeMillis(),
            )
        val firstAt = runCatching { conversationRepository.firstSessionAt() }.getOrNull()
        speechQueue.clear()
        pendingImagePayload = null
        _uiState.update {
            it.copy(
                sessionId = session.id,
                firstChatAt = firstAt ?: session.createdAt,
                input = "",
                pendingImage = null,
                isResponding = false,
                phase = null,
                streamingText = "",
                streamingBubbles = emptyList(),
                isConfirmingCalendar = false,
                isRecording = false,
                isTranscribing = false,
                isTranscribingToInput = false,
                voiceAmplitude = 0f,
                inputHint = null,
                speakingMessageId = null,
                error = null,
                notice = "备份已恢复，我们接着聊",
            )
        }
        restoreCards(session.id)
        watchTimerCards()
    }

    fun onInputChange(value: String) {
        _uiState.update { it.copy(input = value.take(MAX_INPUT_LENGTH)) }
    }

    fun clearInput() {
        _uiState.update { it.copy(input = "") }
    }

    fun toggleInputMode() {
        val current = _uiState.value
        if (current.isRecording || current.isTranscribing) return
        val next = if (current.inputMode == ChatInputMode.TEXT) {
            ChatInputMode.VOICE
        } else {
            ChatInputMode.TEXT
        }
        _uiState.update {
            it.copy(
                inputMode = next,
                inputHint = null,
                focusInputTick = if (next == ChatInputMode.TEXT) it.focusInputTick + 1 else it.focusInputTick,
            )
        }
    }

    fun switchToTextAndFocus() {
        if (_uiState.value.isRecording) return
        _uiState.update {
            it.copy(
                inputMode = ChatInputMode.TEXT,
                inputHint = null,
                focusInputTick = it.focusInputTick + 1,
            )
        }
    }

    fun dismissInputHint() {
        _uiState.update { it.copy(inputHint = null) }
    }

    fun send(text: String = _uiState.value.input) {
        dispatch(text, image = pendingImagePayload)
    }

    /**
     * 选好一张图：先挂到输入栏上方，不立刻发。
     *
     * 发图经常要配一句话（"你看这个""我今天去了这儿"），选完就发等于把话堵回去了。
     * 这里只负责把图读进来，什么时候发由发送键决定。
     */
    fun attachImage(uri: android.net.Uri) {
        val store = imageStore ?: return
        val state = _uiState.value
        if (!state.hasApiKey) {
            _uiState.update { it.copy(notice = "先在设置里接入模型，我才能看图") }
            return
        }
        if (!state.canSendImages) {
            _uiState.update { it.copy(notice = visionBlockedNotice(state.modelName)) }
            return
        }
        if (state.isImportingImage) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingImage = true, error = null) }
            val image = runCatching { store.importImage(uri) }.getOrNull()
            if (image == null) {
                _uiState.update { it.copy(isImportingImage = false, error = "这张图读不出来，换一张试试") }
                return@launch
            }
            // dataUrl 只在这一轮用得上，没必要进 UI 状态；UI 只认缩略图需要的那个 block。
            pendingImagePayload = image
            _uiState.update { it.copy(isImportingImage = false, pendingImage = image.block) }
        }
    }

    fun removePendingImage() {
        pendingImagePayload = null
        _uiState.update { it.copy(pendingImage = null) }
    }

    private fun visionBlockedNotice(model: String): String {
        val name = model.ifBlank { "当前模型" }
        return "$name 看不了图，去设置里换一个支持图片的模型（带「看图」字样的那个）"
    }

    private fun dispatch(rawText: String, image: OutgoingImage?) {
        // 只有线上模型模式：没接模型就不发请求，也不落一条没有回复的消息。
        if (!_uiState.value.hasApiKey) {
            _uiState.update { it.copy(notice = "先在设置里接入模型，我才能回你") }
            return
        }
        val sessionId = _uiState.value.sessionId ?: return
        val trimmed = rawText.trim()
        // 带图时允许没有文字：只发一张图也是一句话。
        if (trimmed.isEmpty() && image == null) return
        // 图挂上去之后用户可能去设置里换了模型，发送前再确认一次。
        if (image != null && !_uiState.value.canSendImages) {
            _uiState.update { it.copy(notice = visionBlockedNotice(it.modelName)) }
            return
        }

        // 新的发送直接取消上一轮：话说到一半被打断是正常的，
        // 不再把输入框锁住等人说完。上一轮没说完的气泡不会落库。
        sendJob?.cancel()
        Diagnostics.info(
            "chat.send",
            mapOf(
                "session" to sessionId.take(8),
                "chars" to trimmed.length.toString(),
                "hasImage" to (image != null).toString(),
            ),
        )
        // 正在播的语音也要一起停：人已经开口了，还念上一句很吵。
        stopSpeaking()

        _uiState.update {
            it.copy(
                input = "",
                // 图跟着这条消息走了，输入栏上的挂件同时撤掉。
                pendingImage = null,
                isResponding = true,
                streamingText = "",
                streamingIndex = 0,
                streamingBubbles = emptyList(),
                phase = AgentPhase.PERCEIVING,
                recalledCount = 0,
                activeSkillName = null,
                lastSkillName = null,
                error = null,
            )
        }
        pendingImagePayload = null

        val job = viewModelScope.launch {
            // 被取消的那一轮也会走到 finally；靠 job 身份判断，
            // 避免它把新一轮刚设好的 isResponding 清掉。
            val self = coroutineContext[Job]
            sendJob = self
            try {
                agentFacade.respond(sessionId, trimmed, image).collect { event ->
                    when (event) {
                        is AgentEvent.PhaseChanged -> _uiState.update { it.copy(phase = event.phase) }
                        is AgentEvent.SkillActivated -> _uiState.update { state ->
                            state.copy(activeSkillName = state.activeSkillName ?: event.skillName)
                        }
                        is AgentEvent.MemoryRecalled -> _uiState.update { it.copy(recalledCount = event.count) }
                        is AgentEvent.TurnStarted -> _uiState.update {
                            it.copy(
                                isResponding = true,
                                streamingText = "",
                                streamingIndex = 0,
                                streamingBubbles = emptyList(),
                            )
                        }
                        is AgentEvent.BubbleStarted -> _uiState.update { state ->
                            // 上一条说完了：先挂到待落库列表里，别让它在屏幕上消失。
                            val settled = if (state.streamingText.isNotBlank()) {
                                state.streamingBubbles + StreamingBubble(state.streamingIndex, state.streamingText)
                            } else {
                                state.streamingBubbles
                            }
                            state.copy(
                                streamingBubbles = settled,
                                streamingText = "",
                                streamingIndex = event.index,
                            )
                        }
                        // 待确认卡通过 ActionCardCommitted 落到浮窗；这里只需要把"确认中"复位。
                        is AgentEvent.ConfirmationRequired -> _uiState.update {
                            it.copy(isConfirmingCalendar = false)
                        }
                        is AgentEvent.Delta -> {
                            _uiState.update { state ->
                                // 只认当前这一条的增量：迟到的旧增量不能串进新气泡。
                                if (event.index != state.streamingIndex) {
                                    state
                                } else {
                                    state.copy(streamingText = state.streamingText + event.text)
                                }
                            }
                            // 边生成边预合成：第一个句号一出现就把首句发出去。
                            // 等气泡落地再合成，那一段网络往返就全落在"她该开口了"的空白里。
                            if (_uiState.value.autoPlayTts) {
                                speechPrefetcher?.warmFromStreaming(_uiState.value.streamingText)
                            }
                        }
                        is AgentEvent.BubbleCommitted -> {
                            _uiState.update { state ->
                                state.copy(
                                    streamingText = if (event.message.burstIndex == state.streamingIndex) {
                                        ""
                                    } else {
                                        state.streamingText
                                    },
                                    streamingBubbles = state.streamingBubbles
                                        .filterNot { it.index == event.message.burstIndex },
                                )
                            }
                            // 逐条朗读：一轮多条时每条落地就读一条，图片/贴纸/卡片由 playSpeech 自行跳过。
                            if (_uiState.value.autoPlayTts) {
                                playSpeech(event.message, isAutoPlay = true)
                            }
                        }
                        // 卡片已经落库，消息流会把它带进列表；这里不需要额外状态。
                        // 卡片不再进对话流：它作为浮窗出现，处理完落到「事件」箱。
                        is AgentEvent.ActionCardCommitted -> _uiState.update {
                            it.copy(focusedCardId = event.message.id)
                        }
                        // 贴纸同理：它不参与流式，落地后由消息流带进列表。
                        is AgentEvent.StickerCommitted -> Unit
                        is AgentEvent.TurnCompleted -> {
                            _uiState.update { state ->
                                state.copy(
                                    isResponding = false,
                                    phase = null,
                                    streamingText = "",
                                    streamingBubbles = emptyList(),
                                    recalledCount = event.recalledCount,
                                    lastSkillName = state.activeSkillName,
                                    activeSkillName = null,
                                )
                            }
                            maintenanceScheduler.nudge(sessionId)
                            watchTimerCards()
                        }
                        is AgentEvent.Failed -> _uiState.update {
                            it.copy(
                                isResponding = false,
                                phase = null,
                                streamingText = "",
                                streamingBubbles = emptyList(),
                                activeSkillName = null,
                                error = event.reason,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (sendJob === self) {
                    _uiState.update {
                        it.copy(
                            isResponding = false,
                            phase = null,
                            streamingText = "",
                            streamingBubbles = emptyList(),
                            error = e.message ?: "连接断开了，再试一次？",
                        )
                    }
                }
            } finally {
                if (sendJob === self) {
                    _uiState.update {
                        it.copy(
                            isResponding = false,
                            phase = null,
                            streamingText = "",
                            streamingBubbles = emptyList(),
                            activeSkillName = null,
                        )
                    }
                }
            }
        }
        // launch 在 Main.immediate 上会同步跑到第一个挂起点，sendJob 在体内已经赋过值；
        // 这里再兜一次，覆盖调度器不是 immediate 的情况。
        if (sendJob !== job) sendJob = job
    }

    /**
     * 卡片按钮统一从这里进：执行在 [ActionCardService]，这里只管 UI 状态
     * （确认时禁用按钮、失败时把原因挂到提示区）。
     */
    fun onCardAction(messageId: String, action: CardAction) {
        when (action) {
            CardAction.CONFIRM, CardAction.RETRY -> confirmCard(messageId)
            CardAction.CANCEL -> runCardAction { cardService?.cancelCalendar(messageId) }
            CardAction.CANCEL_TIMER -> runCardAction { cardService?.cancelTimer(messageId) }
            else -> Unit
        }
    }

    private fun confirmCard(messageId: String) {
        val service = cardService ?: return
        if (_uiState.value.isConfirmingCalendar) return
        _uiState.update { it.copy(isConfirmingCalendar = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { service.confirmCalendar(messageId) }.getOrNull()
            _uiState.update {
                it.copy(
                    isConfirmingCalendar = false,
                    error = result?.takeIf { r -> !r.success }?.message,
                )
            }
        }
    }

    private fun runCardAction(block: suspend () -> Any?) {
        viewModelScope.launch { quietly(block) }
    }

    /**
     * 卡片对账是尽力而为的：读库失败不该冒到 UI，更不该中断聊天。
     * 用显式 try/catch 而不是 runCatching，是为了别把 CancellationException 一起吞掉。
     */
    private suspend fun quietly(block: suspend () -> Any?) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 卡片状态对不上只是显示问题，下一轮刷新会修正。
        }
    }

    /**
     * 打开「事件」前对一次账：过期的待确认卡当场改成过期，
     * 已经响过的倒计时卡把「取消提醒」收掉。
     */
    fun refreshCards() {
        val service = cardService ?: return
        val sessionId = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            quietly { service.expireDue(sessionId) }
            quietly { service.reconcileTimers(sessionId) }
        }
    }

    /**
     * 关掉卡片浮窗。
     *
     * 卡片不会因此消失——它已经在「事件」箱里了；这里只是把它从"眼前"移开。
     * 待确认的日历卡即便被关掉，也仍然可以从「事件」里重新确认。
     */
    fun dismissFocusedCard() {
        _uiState.update { it.copy(focusedCardId = null) }
    }

    /**
     * 冷启动/恢复备份后：清算过期卡，并把还活着的待确认卡浮出来一次。
     * 从「事件」页回来时不走这里——用户刚在那儿看过，弹回去会像关不掉的窗口。
     */
    private suspend fun restoreCards(sessionId: String) {
        val service = cardService ?: return
        quietly { service.expireDue(sessionId) }
        quietly { service.reconcileTimers(sessionId) }
        cardService.latestPending(sessionId)?.let { pending ->
            _uiState.update { it.copy(focusedCardId = pending.id) }
        }
    }

    /**
     * 只要还有倒计时卡挂着，就隔一会儿对一次账；没有就退出。
     *
     * 用轮询而不是"等到 triggerAt 再醒"：闹钟可能被 ROM 掐掉、也可能被用户提前取消，
     * 按时间算出来的那一刻并不可靠，而这里要的只是"卡片别一直错着"。
     */
    private fun watchTimerCards() {
        val service = cardService ?: return
        val sessionId = _uiState.value.sessionId ?: return
        if (timerWatchJob?.isActive == true) return
        timerWatchJob = viewModelScope.launch {
            while (true) {
                val armed = runCatching { service.hasArmedTimers(sessionId) }.getOrDefault(false)
                if (!armed) return@launch
                delay(TIMER_WATCH_INTERVAL_MS)
                quietly { service.reconcileTimers(sessionId) }
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    /** 给 UI 层一个轻量的提示出口（例如权限被拒后引导重试）。 */
    fun showNotice(text: String) {
        _uiState.update { it.copy(notice = text) }
    }

    /** 点了图片入口但当前模型看不了图：说清楚原因和下一步，别只是把按钮变灰。 */
    fun notifyVisionBlocked() {
        _uiState.update { it.copy(notice = visionBlockedNotice(it.modelName)) }
    }

    fun dismissProactive() {
        _uiState.value.proactiveSuggestion?.let { dismissProactiveById(it.id) }
    }

    fun actOnProactive() {
        _uiState.value.proactiveSuggestion?.let { actOnProactiveById(it.id) }
    }

    /** 承诺类提醒：标记目标完成，并留一张可回溯的完成卡。 */
    fun completeProactiveGoal() {
        _uiState.value.proactiveSuggestion?.let { completeProactiveGoalById(it.id) }
    }

    /*
     * 「事件」页里可以同时看到好几条主动建议，所以动作要能按 id 定位。
     * 页头横幅仍然只展示最新一条，走上面的无参版本即可。
     */

    fun dismissProactiveById(id: String) {
        val suggestion = _uiState.value.proactiveSuggestions.firstOrNull { it.id == id } ?: return
        _uiState.update { state ->
            val remaining = state.proactiveSuggestions.filterNot { it.id == id }
            state.copy(proactiveSuggestions = remaining, proactiveSuggestion = remaining.firstOrNull())
        }
        viewModelScope.launch {
            runCatching {
                proactiveRepository?.setStatus(suggestion.id, ProactiveStatus.DISMISSED)
            }
        }
    }

    fun actOnProactiveById(id: String) {
        val suggestion = _uiState.value.proactiveSuggestions.firstOrNull { it.id == id } ?: return
        _uiState.update { state ->
            val remaining = state.proactiveSuggestions.filterNot { it.id == id }
            state.copy(
                proactiveSuggestions = remaining,
                proactiveSuggestion = remaining.firstOrNull(),
                input = suggestion.body,
            )
        }
        viewModelScope.launch {
            runCatching {
                proactiveRepository?.setStatus(suggestion.id, ProactiveStatus.ACTED)
            }
        }
    }

    fun completeProactiveGoalById(id: String) {
        val suggestion = _uiState.value.proactiveSuggestions.firstOrNull { it.id == id } ?: return
        val goalId = suggestion.relatedId
        _uiState.update { state ->
            val remaining = state.proactiveSuggestions.filterNot { it.id == id }
            state.copy(proactiveSuggestions = remaining, proactiveSuggestion = remaining.firstOrNull())
        }
        viewModelScope.launch {
            val repository = goalRepository
            val marked = goalId == null || (
                repository != null &&
                    runCatching {
                        repository.setStatus(goalId, GoalStatus.DONE, System.currentTimeMillis())
                    }.isSuccess
                )
            runCatching {
                proactiveRepository?.setStatus(suggestion.id, ProactiveStatus.ACTED)
            }
            val goalTitle = if (goalId != null) {
                runCatching { repository?.byId(goalId)?.title }.getOrNull()
            } else {
                null
            }
            val sessionId = _uiState.value.sessionId
            if (sessionId != null) {
                val message = ChatMessages.card(
                    id = Ids.newId("m"),
                    sessionId = sessionId,
                    payload = ActionCardFactory.goalDone(goalTitle, marked, System.currentTimeMillis()),
                    createdAt = System.currentTimeMillis(),
                )
                runCatching { conversationRepository.appendMessage(message) }
                    .onSuccess { _uiState.update { state -> state.copy(focusedCardId = message.id) } }
            }
        }
    }

    /** 按住说话：按下即开始录音。 */
    fun startVoicePress() {
        val recorder = audioRecorder
        if (recorder == null || speechToText == null || !speechToText.isConfigured) {
            _uiState.update { it.copy(error = "语音需要配置 API Key 并授予录音权限") }
            return
        }
        if (_uiState.value.isRecording || _uiState.value.isTranscribing) return
        if (!recorder.supported) {
            _uiState.update { it.copy(error = "还没有录音权限，去设置里允许后再试") }
            return
        }
        // 半双工：按住说话先停掉 TTS。否则外放的声音会被麦克风原样录进去，
        // 转写出来就是她自己在念刚才那段回复。
        stopSpeaking()
        try {
            recorder.start()
            voiceStartedAt = System.currentTimeMillis()
            recordingLimitJob?.cancel()
            recordingLimitJob = viewModelScope.launch {
                delay(MAX_VOICE_DURATION_MS)
                if (_uiState.value.isRecording) {
                    finishVoicePress(VoiceReleaseAction.SEND)
                }
            }
            _uiState.update {
                it.copy(
                    isRecording = true,
                    voiceAmplitude = 0f,
                    error = null,
                    inputHint = null,
                )
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(error = e.message ?: "无法开始录音") }
        }
    }

    /**
     * 松手收尾：按松手前手指所在区域决定意图。
     * - [VoiceReleaseAction.CANCEL]：直接丢弃本次录音；
     * - [VoiceReleaseAction.CONVERT_TO_TEXT]：转写后回填进文本输入框并切回文本编辑，方便修改后再发；
     * - [VoiceReleaseAction.SEND]：没有文字草稿时直接作为消息发出；已有文字草稿时追加到草稿末尾，避免吞掉用户先打的字。
     */
    fun finishVoicePress(action: VoiceReleaseAction = VoiceReleaseAction.SEND) {
        val recorder = audioRecorder
        val stt = speechToText
        if (recorder == null || stt == null || !_uiState.value.isRecording) return
        recordingLimitJob?.cancel()
        recordingLimitJob = null

        if (action == VoiceReleaseAction.CANCEL) {
            cancelRecording()
            return
        }
        // 手滑点了一下就松手：这种录音只有底噪，转写出来是空串或乱码，
        // 直接当取消处理，比发一条"呃"出去好。
        if (System.currentTimeMillis() - voiceStartedAt < MIN_VOICE_HOLD_MS) {
            cancelRecording()
            _uiState.update { it.copy(inputHint = "说话时间太短，按住再说一次") }
            return
        }

        val hasTextDraft = _uiState.value.input.isNotBlank()
        val toInputBox = action == VoiceReleaseAction.CONVERT_TO_TEXT || hasTextDraft
        _uiState.update {
            it.copy(
                isRecording = false,
                voiceAmplitude = 0f,
                isTranscribing = true,
                isTranscribingToInput = toInputBox,
                inputMode = if (toInputBox) ChatInputMode.TEXT else it.inputMode,
            )
        }
        viewModelScope.launch {
            try {
                /*
                 * 松手后先让录音线程多跑一小段，再真正 stop。
                 *
                 * AudioRecord 的 HAL/蓝牙缓冲通常还有几十毫秒没被 read 出来，立刻 stop 会把
                 * 最后一个字切掉。100~200ms 是按住说话类应用的常见收尾余量；150ms 刚好覆盖
                 * 50ms 的读取块和常见设备缓冲，又不会把下一句话录进来。
                 */
                delay(VOICE_STOP_GRACE_MS)
                // 这段延迟里用户可能已经取消；取消了就别再把录音当正常结果转写。
                if (!_uiState.value.isTranscribing) return@launch
                val wav = recorder.stop()
                if (wav == null) {
                    _uiState.update {
                        it.copy(
                            isTranscribing = false,
                            isTranscribingToInput = false,
                            inputHint = "没录到声音，再试一次？",
                        )
                    }
                    return@launch
                }
                stt.transcribe(wav)
                    .onSuccess { text ->
                        val trimmed = text.trim()
                        if (trimmed.isEmpty()) {
                            _uiState.update {
                                it.copy(
                                    isTranscribing = false,
                                    isTranscribingToInput = false,
                                    inputHint = "没听清，再说一次试试？",
                                )
                            }
                            return@onSuccess
                        }
                        if (toInputBox) {
                            _uiState.update { state ->
                                val draft = state.input
                                val merged = if (draft.isBlank()) {
                                    trimmed
                                } else {
                                    (draft.trimEnd() + " " + trimmed).take(MAX_INPUT_LENGTH)
                                }
                                state.copy(
                                    input = merged,
                                    inputMode = ChatInputMode.TEXT,
                                    isTranscribing = false,
                                    isTranscribingToInput = false,
                                    focusInputTick = state.focusInputTick + 1,
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isTranscribing = false,
                                    isTranscribingToInput = false,
                                )
                            }
                            send(trimmed)
                        }
                    }
                    .onFailure { error ->
                        _uiState.update {
                            it.copy(
                                isTranscribing = false,
                                isTranscribingToInput = false,
                                error = error.message ?: "识别失败，再试一次",
                            )
                        }
                    }
            } catch (e: CancellationException) {
                // ViewModel 被清掉时也要把麦克风收回来，别让它继续录到 120 秒上限。
                recorder.cancel()
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isTranscribing = false,
                        isTranscribingToInput = false,
                        error = e.message ?: "录音失败",
                    )
                }
            }
        }
    }

    fun cancelRecording() {
        recordingLimitJob?.cancel()
        recordingLimitJob = null
        audioRecorder?.cancel()
        _uiState.update {
            it.copy(
                isRecording = false,
                voiceAmplitude = 0f,
                isTranscribing = false,
                isTranscribingToInput = false,
            )
        }
    }

    /** 手动点按朗读某条回复；再次点按停止。 */
    fun speak(message: ChatMessage) {
        playSpeech(message, isAutoPlay = false)
    }

    /**
     * 朗读一条回复。
     *
     * 两个和以前不同的地方：
     * - 不再整段合成：按句切开，第一段合成完就开播，后面的段边播边合成；
     * - 自动朗读改为排队：一轮多条气泡会连续落地，直接抢播会让前一条只响半句。
     *
     * 自动朗读失败不打扰用户：模型供应商不支持语音、网络抖动都很常见，
     * 静默失败比每轮弹一次错误更合适。
     */
    private fun playSpeech(message: ChatMessage, isAutoPlay: Boolean) {
        // 录音/识别期间不要自动播报：同一路外放会被麦克风录进去。
        // 手动点朗读时给一句提示，避免用户以为按钮坏了。
        if (_uiState.value.isRecording || _uiState.value.isTranscribing) {
            if (!isAutoPlay) {
                _uiState.update { it.copy(error = "正在录音或识别，先松开再说") }
            }
            return
        }
        // 贴纸、卡片、纯图片没有可读文本，直接跳过，不报错。
        if (!MessageProjection.isSpeakable(message)) return
        val player = audioPlayer
        val tts = textToSpeech
        if (player == null || tts == null || !tts.isConfigured) {
            if (!isAutoPlay) _uiState.update { it.copy(error = "朗读需要配置 API Key") }
            return
        }
        // 点同一条 = 停止。
        if (_uiState.value.speakingMessageId == message.id) {
            stopSpeaking()
            return
        }
        // 手动点一条：打断当前这条，也清掉排队等着的。
        if (!isAutoPlay) stopSpeaking()
        if (speechQueue.any { it.id == message.id }) return
        speechQueue.add(message)
        // 入队就先把开头几段发出去：轮到它的时候不用再等一轮网络往返。
        // 一轮多条气泡时，后面那条在第一条还在播的时候就已经合成好了。
        SpeechChunker.split(MessageProjection.text(message))
            .take(PREFETCH_AHEAD)
            .forEach { speechPrefetcher?.warm(it) }
        drainSpeechQueue(isAutoPlay)
    }

    /** 顺序播报队列。自动朗读一次会排进好几条，抢播等于只剩最后一条能听见。 */
    private fun drainSpeechQueue(isAutoPlay: Boolean) {
        if (speechJob?.isActive == true) return
        speechJob = viewModelScope.launch {
            val self = coroutineContext[Job]
            var failure: String? = null
            try {
                while (true) {
                    val next = speechQueue.removeFirstOrNull() ?: break
                    // 合成期间用户可能在设置里关掉了自动朗读。
                    if (isAutoPlay && !_uiState.value.autoPlayTts) break
                    _uiState.update { it.copy(speakingMessageId = next.id) }
                    speakOne(next)?.let { failure = it }
                }
            } finally {
                if (speechJob === self) {
                    speechJob = null
                    _uiState.update {
                        it.copy(
                            speakingMessageId = null,
                            error = if (!isAutoPlay && failure != null) failure else it.error,
                        )
                    }
                }
            }
        }
    }

    /** 播完一条；返回失败原因（没有失败返回 null）。 */
    private suspend fun speakOne(message: ChatMessage): String? {
        val player = audioPlayer ?: return null
        // 合成一律走预取器：它才带磁盘缓存。直接调 tts 会绕开缓存，重播又要重新请求。
        val prefetcher = speechPrefetcher ?: return null
        val segments = SpeechChunker.split(MessageProjection.text(message))
        if (segments.isEmpty()) return null
        // 音色固定为 stella；语气差异走本地语速/音高，不随供应商默认值漂移。
        val rate = _uiState.value.speechRate
        val pitch = _uiState.value.speechPitch
        var failure: String? = null
        return try {
            segments.forEachIndexed { index, segment ->
                // 始终保持两段在路上：播第 i 段时，i+1、i+2 已经在合成。
                // 只在开头预取两段是不够的——第三段开始又会在两句之间空等一轮往返。
                repeat(PREFETCH_AHEAD) { offset ->
                    segments.getOrNull(index + 1 + offset)?.let { prefetcher.warm(it) }
                }
                val audio = prefetcher.take(segment)
                val wav = audio.getOrNull()
                if (wav == null) {
                    // 单段失败不掐掉整条：后面还有句子要读。
                    failure = audio.exceptionOrNull()?.message
                    return@forEachIndexed
                }
                playAndWait(player, wav, rate, pitch)
            }
            failure
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message
        }
    }

    /** 播一段并等它播完。回调没来也不能卡死整条播报，按 PCM 长度估个上限兜底。 */
    private suspend fun playAndWait(
        player: AudioPlayer,
        wav: ByteArray,
        rate: Float,
        pitch: Float,
    ) {
        val done = CompletableDeferred<Unit>()
        player.play(wav, rate, pitch) { done.complete(Unit) }
        try {
            val budget = estimatedDurationMs(wav, rate) + PLAYBACK_TIMEOUT_SLACK_MS
            withTimeoutOrNull(budget) { done.await() }
        } finally {
            if (!done.isCompleted) runCatching { player.stop() }
        }
    }

    /** 24 kHz / 16-bit / 单声道：每秒 48000 字节。 */
    private fun estimatedDurationMs(wav: ByteArray, rate: Float): Long {
        val pcmBytes = (wav.size - WAV_HEADER_BYTES).coerceAtLeast(0)
        val speed = rate.coerceIn(0.5f, 2f)
        return (pcmBytes * 1000L / BYTES_PER_SECOND / speed).toLong()
    }

    private fun stopSpeaking() {
        speechQueue.clear()
        speechJob?.cancel()
        speechJob = null
        // 预取也要一起作废：被打断之后那些音频不会再播，留着只是占内存和流量。
        speechPrefetcher?.clear()
        audioPlayer?.stop()
        if (_uiState.value.speakingMessageId != null) {
            _uiState.update { it.copy(speakingMessageId = null) }
        }
    }

    override fun onCleared() {
        recordingLimitJob?.cancel()
        stopSpeaking()
        audioRecorder?.cancel()
        audioPlayer?.release()
        super.onCleared()
    }

    private suspend fun currentPersonaName(): String =
        runCatching { personaRepository.core().name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: _uiState.value.personaName

    private suspend fun ongoingTitle(): String = "和${currentPersonaName()}的对话"

    private companion object {
        const val MAX_INPUT_LENGTH = 2000

        /** 按住不足这么久就松手，视为误触：不转写、不发送。 */
        const val MIN_VOICE_HOLD_MS = 400L

        /**
         * 松手后继续录音的收尾余量。
         *
         * AudioRecord 的 HAL/蓝牙链路通常还有几十毫秒的缓冲；100~200ms 是按住说话类
         * 应用的常见范围，150ms 在"收住最后一个字"和"不录进下一句"之间比较稳。
         * 如果蓝牙耳机上仍偶发截断，可以只把这个常量调到 200~250ms。
         */
        const val VOICE_STOP_GRACE_MS = 150L

        /** 单次语音最长 120 秒，与 DeepSeek ASR 上限一致。 */
        const val MAX_VOICE_DURATION_MS = 120_000L

        /** 标准 WAV 头长度；播放器按 PCM 估时长时要扣掉。 */
        const val WAV_HEADER_BYTES = 44

        /** 24 kHz × 16 bit × 单声道 = 每秒 48000 字节。 */
        const val BYTES_PER_SECOND = 48_000L

        /** 播放回调迟到时的兜底余量。 */
        const val PLAYBACK_TIMEOUT_SLACK_MS = 3_000L

        /**
         * 一条消息预先合成几段。
         *
         * 两段刚好盖住"正在播的这段 + 下一段"：再多就压着用户的打断了，
         * 少一段又会在第二句开头卡一个网络往返。
         */
        const val PREFETCH_AHEAD = 2

        /** 倒计时卡对账间隔：够短，用户不会盯着一个错卡片超过几秒；够长，查询可以忽略。 */
        const val TIMER_WATCH_INTERVAL_MS = 5_000L
    }
}
