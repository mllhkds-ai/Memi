package com.memi.domain.agent

import com.memi.domain.model.ChatMessage
import com.memi.domain.model.OutgoingImage
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.ToolExecution
import kotlinx.coroutines.flow.Flow

/** 一次交互是显式状态机，而不是一次 LLM 调用。 */
enum class AgentPhase(val label: String) {
    PERCEIVING("在想"),
    RETRIEVING("回想"),
    PLANNING("斟酌"),
    TOOLING("动手"),
    GENERATING("在写"),
    VALIDATING("再看一眼"),
    ACTING("收好"),
    DONE("好了"),
}

sealed interface AgentEvent {
    data class PhaseChanged(val phase: AgentPhase) : AgentEvent

    data class SkillActivated(
        val skillId: String,
        val skillName: String,
    ) : AgentEvent

    data class ConfirmationRequired(
        val draft: CalendarEventDraft,
        val prompt: String,
        /** P1 起待确认卡会落库；M1 阶段为 null。 */
        val cardMessageId: String? = null,
    ) : AgentEvent

    data class MemoryRecalled(val count: Int) : AgentEvent

    /**
     * 一轮开始。`plannedBubbles` 是节奏决策器的预期条数，
     * 实际条数以 [BubbleStarted] 为准——模型可能少分或多分。
     */
    data class TurnStarted(val turnId: String, val plannedBubbles: Int = 1) : AgentEvent

    /** 某一条气泡开始生成，`index` 从 0 开始。 */
    data class BubbleStarted(val turnId: String, val index: Int) : AgentEvent

    /** 流式增量。 */
    data class Delta(val turnId: String, val index: Int, val text: String) : AgentEvent

    /** 一条气泡已落库。UI 用 message 覆盖流式草稿，保证校验/降级后的文本一致。 */
    data class BubbleCommitted(val message: ChatMessage) : AgentEvent

    /**
     * 一张贴纸已落库。
     *
     * 贴纸不参与流式：它是在正文说完之后才出现的，所以单独一个事件，
     * UI 不需要为它维护草稿状态，消息流会把它带进列表。
     */
    data class StickerCommitted(val message: ChatMessage) : AgentEvent

    /** 一张动作卡已落库。卡片会滚动、可回溯，不需要 UI 再拼一份。 */
    data class ActionCardCommitted(val message: ChatMessage) : AgentEvent

    /** 一轮结束。 */
    data class TurnCompleted(
        val turnId: String,
        val recalledCount: Int,
        val usedLocalFallback: Boolean,
    ) : AgentEvent

    data class Failed(val reason: String) : AgentEvent
}

data class ConsolidationOutcome(
    val createdMemories: Int,
    val summarizedMessages: Int,
    val summary: String?,
    /** 这次整理里被「又说了一遍」而强化的旧事，不算新记忆。 */
    val reinforcedMemories: Int = 0,
    /** 「最近的你」这段有没有被重写。 */
    val digestUpdated: Boolean = false,
    /** 用户在对话里明确给她的称呼，非空时由整理流程采纳。 */
    val nickname: String? = null,
)

interface AgentFacade {
    /**
     * 接收一条用户消息，驱动完整 Agent Loop。
     * 用户消息与回复都由 Agent 负责落库，UI 只消费事件。
     *
     * [image] 不为空时这一轮带图：图片会作为消息块落库，同时内联进发给模型的
     * 当前轮消息。此时 [userText] 允许为空——只发一张图也是一句话。
     */
    fun respond(
        sessionId: String,
        userText: String,
        image: OutgoingImage? = null,
    ): Flow<AgentEvent>

    /** 会话整理（轻量巩固）：摘要 + 候选记忆晋升，可重复调用。 */
    suspend fun consolidate(sessionId: String): ConsolidationOutcome

    /** 用户在确认卡片上点“确认”后才执行写入。 */
    suspend fun confirmCalendarEvent(sessionId: String, draft: CalendarEventDraft): ToolExecution

    /** 用户取消写入：只记录审计并留一句确认，不碰系统日历。 */
    suspend fun cancelCalendarEvent(sessionId: String, draft: CalendarEventDraft)

    /** 取消已经排上的倒计时；没有工具执行器时返回 false。 */
    suspend fun cancelTimer(notificationId: Int): Boolean = false
}
