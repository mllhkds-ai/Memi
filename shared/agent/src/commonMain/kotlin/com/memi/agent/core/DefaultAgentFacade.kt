package com.memi.agent.core

import com.memi.agent.card.ActionCardFactory
import com.memi.agent.generation.BurstParser
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.generation.PromptCacheMeter
import com.memi.agent.generation.StickerParser
import com.memi.agent.intention.IntentionMiner
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.memory.WorkingMemory
import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionEngine
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.planning.CalendarIntentParser
import com.memi.agent.planning.CalendarWriteIntentParser
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.planning.ReplyRhythmPlanner
import com.memi.agent.planning.RhythmSignals
import com.memi.agent.reminder.ReminderDraft
import com.memi.agent.reminder.ReminderOrigin
import com.memi.agent.reminder.ReminderResolution
import com.memi.agent.reminder.ReminderResolver
import com.memi.agent.reminder.ReminderSlotParser
import com.memi.agent.routing.RouteDecision
import com.memi.agent.routing.RouteGate
import com.memi.agent.routing.RoutedTool
import com.memi.agent.routing.RoutedToolPolicy
import com.memi.agent.routing.SemanticRouter
import com.memi.agent.skill.BuiltInSkills
import com.memi.agent.skill.DailyReviewService
import com.memi.agent.skill.SkillRouter
import com.memi.agent.skill.SkillSelection
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.audit.AgentAuditType
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.agent.AgentEvent
import com.memi.domain.agent.AgentFacade
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.agent.AgentPhase
import com.memi.domain.agent.ConsolidationOutcome
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.ContextBudget
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.MemoryDigest
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Mood
import com.memi.domain.model.OutgoingImage
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.TimeProvider
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.CalendarRange
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.SkillSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.min

class DefaultAgentFacade(
    private val conversationRepository: ConversationRepository,
    private val personaRepository: PersonaRepository,
    private val languageModel: LanguageModel,
    private val perceptionEngine: PerceptionEngine,
    private val memoryGateway: MemoryGateway,
    private val policyPlanner: PolicyPlanner,
    private val promptBuilder: PromptBuilder,
    private val validator: PersonaValidator,
    private val extractor: MemoryCandidateExtractor,
    private val memoryWriter: MemoryWriter,
    private val consolidator: SessionConsolidator,
    private val time: TimeProvider,
    private val toolExecutor: AssistantToolExecutor? = null,
    private val skillRouter: SkillRouter? = null,
    private val dailyReviewService: DailyReviewService? = null,
    private val skillSettingsRepository: SkillSettingsRepository? = null,
    private val auditRepository: AgentAuditRepository? = null,
    private val intentionMiner: IntentionMiner? = null,
    private val promptCacheMeter: PromptCacheMeter? = null,
    private val semanticRouter: SemanticRouter? = null,
    private val relationship: RelationshipDynamics = RelationshipDynamics(time),
    /** 提醒的日期算术统一用这个时区；测试注入固定时区，设备上用系统时区。 */
    private val reminderZone: TimeZone = TimeZone.currentSystemDefault(),
) : AgentFacade {

    private val workingMemories = mutableMapOf<String, WorkingMemory>()
    private val workingMutex = Mutex()

    /**
     * 每个会话一把轮锁：同一会话的下一轮会等上一轮把话说完、落完库再开始。
     * UI 侧"发送即取消上一轮"是取消信号，这里是兜底——取消是协作式的，
     * 上一轮可能正卡在落库中间，不等它收尾就会读到半截工作记忆。
     */
    private val turnMutexes = mutableMapOf<String, Mutex>()
    private val turnMutexGuard = Mutex()

    /**
     * 会话级的"待澄清提醒"。
     *
     * 规则/模型说「等下一点」时，我们只知道是 1 点，不知道上午还是下午；
     * 这里把草稿留住，下一轮合并回答后再裁决——问的时候绝不先排闹钟。
     */
    private val pendingReminders = mutableMapOf<String, PendingReminder>()
    private val pendingReminderGuard = Mutex()

    private data class PendingReminder(
        val draft: ReminderDraft,
        val askedAt: Long,
        /** 如果这是对某张已有提醒卡的修改，澄清完要替换掉那一张。 */
        val replaceMessageId: String? = null,
    )

    private data class ActiveTimerCard(
        val message: ChatMessage,
        val notificationId: Int,
        val label: String?,
    )

    private sealed interface ReminderTurn {
        data class Armed(val outcome: ToolExecution) : ReminderTurn
        data object Answered : ReminderTurn
        data object None : ReminderTurn
    }

    private suspend fun turnMutex(sessionId: String): Mutex =
        turnMutexGuard.withLock { turnMutexes.getOrPut(sessionId) { Mutex() } }

    override fun respond(
        sessionId: String,
        userText: String,
        image: OutgoingImage?,
    ): Flow<AgentEvent> = flow {
        val turnStartedAt = time.nowMillis()
        var traceTurnId: String? = null
        val caption = userText.trim()
        if (caption.isEmpty() && image == null) {
            emit(AgentEvent.Failed("说点什么吧，我在听。"))
            return@flow
        }
        // 只发图不打字也是完整的一句话：给感知、路由、规划一个占位文本，
        // 让整条链路不用到处判断"有没有字"，落库的正文仍然只有用户真正打的字。
        val text = caption.ifBlank { IMAGE_ONLY_TEXT }

        // 只有线上模型模式：没有接入模型就不进入对话流程，也不落库。
        // 唯一例外是自伤风险——那种情况下必须先把求助信息说清楚，不能只回一句"去设置"。
        if (!languageModel.isConfigured) {
            val preCheck = perceptionEngine.analyze(text = text, recent = emptyList())
            if (preCheck.risk != SafetyRisk.SELF_HARM) {
                Diagnostics.warn(
                    "agent.not_configured",
                    mapOf("hasImage" to (image != null).toString()),
                )
                emit(
                    AgentEvent.Failed(
                        "还没有接入模型。去设置里填一个 API Key，我就能开口了。",
                    ),
                )
                return@flow
            }
        }

        val gate = turnMutex(sessionId)
        gate.lock()
        try {
            val now = time.nowMillis()
            val turnId = Ids.newId("turn")
            traceTurnId = turnId
            val userMessage = if (image != null) {
                ChatMessages.image(
                    id = Ids.newId("m"),
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    image = image.block,
                    createdAt = now,
                    caption = caption.ifBlank { null },
                    turnId = turnId,
                )
            } else {
                ChatMessages.text(
                    id = Ids.newId("m"),
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    text = text,
                    createdAt = now,
                    turnId = turnId,
                )
            }
            conversationRepository.appendMessage(userMessage)
            ensureSessionTitle(sessionId, text)
            // TurnStarted 要等节奏决策之后再发：条数是这一轮的一部分，
            // 先发一个猜的 1，UI 就没法预排位置。

            emit(AgentEvent.PhaseChanged(AgentPhase.PERCEIVING))
            val persona = personaRepository.core()
            val growth = runCatching { personaRepository.growth() }.getOrDefault(PersonaGrowth.default())
            val previousState = personaRepository.state()
            val working = obtainWorkingMemory(sessionId)
            working.append(userMessage)

            val perception = perceptionEngine.analyze(
                text = text,
                recent = working.snapshot().map { it.role to it.content },
            )

            val enabledSkillIds = skillSettingsRepository?.enabledSkillIds?.value
            val skills: List<SkillSelection> = skillRouter
                ?.let { router ->
                    runCatching { router.route(text, enabledSkillIds) }.getOrDefault(emptyList())
                }
                ?: emptyList()
            skills.forEach { selection ->
                emit(AgentEvent.SkillActivated(selection.manifest.id, selection.manifest.name))
                recordSkillAudit(sessionId, selection)
            }

            if (skills.any { it.manifest.id == CALENDAR_WRITE_SKILL_ID }) {
                val draft = CalendarWriteIntentParser.parse(text, time.nowMillis())
                if (draft != null) {
                    recordActionAudit(sessionId, AgentAuditType.ACTION_REQUESTED, success = true)
                    val reply = "我准备把「${draft.title}」写进日历：" +
                        "${CalendarWriteIntentParser.formatDraftTime(draft, time.nowMillis())}。确认后我就写入。"
                    completeDirectReply(
                        sessionId = sessionId,
                        turnId = turnId,
                        userText = text,
                        working = working,
                        previousState = previousState,
                        perception = perception,
                        reply = reply,
                        confirmation = draft,
                        emitEvent = { event -> emit(event) },
                    )
                } else {
                    completeDirectReply(
                        sessionId = sessionId,
                        turnId = turnId,
                        userText = text,
                        working = working,
                        previousState = previousState,
                        perception = perception,
                        reply = "要记什么？时间跟事一起说，像「明天下午三点约牙医」。",
                        confirmation = null,
                        emitEvent = { event -> emit(event) },
                    )
                }
                return@flow
            }

            // 提醒不再由规则直接落闹钟：规则只出槽位，能不能排由 ReminderResolver 裁决。
            // 有歧义就先把草稿留在会话里、问一句；澄清回答也走同一条路径。
            var toolOutcome: ToolExecution? = null
            when (
                val reminderTurn = handleReminderTurn(
                    sessionId = sessionId,
                    userText = text,
                    turnId = turnId,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    emitEvent = { event -> emit(event) },
                )
            ) {
                is ReminderTurn.Armed -> toolOutcome = reminderTurn.outcome
                ReminderTurn.Answered -> return@flow
                ReminderTurn.None -> Unit
            }
            /*
             * 日历查询和每日回顾以前在这里用关键词规则直接执行，这是"答非所问"的主要来源：
             * 「今天安排得一团糟」同时含"安排"和"今天"，真的会去查日历；
             * 「回顾一下我小时候」只要带"回顾"，回复就会变成今天的日报。
             *
             * 现在这两类只由语义路由决定（它看整句意思，且宁可不给工具）。
             * 规则层只保留确定性极高的两种：提醒槽位、写日历草稿（后者还要用户确认）。
             */
            toolOutcome?.let { outcome -> recordToolAudit(sessionId, outcome) }
            // 卡片先不贴：等这一轮的气泡说完再贴（见 ACTING 段）。
            // 先出卡再出话，会把"思考中"那条顶下去，看着像画面在跳。

            emit(AgentEvent.PhaseChanged(AgentPhase.RETRIEVING))
            // 规则没给出动作时，才用一次短分类兜底；它和记忆召回并发，不额外拖慢。
            var route: RouteDecision? = null
            val recalled: List<MemoryDigest> =
                if (toolOutcome == null &&
                    semanticRouter != null &&
                    languageModel.isConfigured &&
                    RouteGate.shouldRoute(text)
                ) {
                    val router = semanticRouter
                    coroutineScope {
                        val routeDeferred = async {
                            runCatching {
                                router.route(
                                    text = text,
                                    recent = working.snapshot().map { it.role to it.content },
                                    nowMillis = now,
                                    enabledSkillIds = enabledSkillIds,
                                    assistantName = persona.name,
                                )
                            }.getOrNull()
                        }
                        val memories = if (perception.risk == SafetyRisk.SELF_HARM) {
                            emptyList()
                        } else {
                            memoryGateway.recall(text, perception)
                        }
                        route = routeDeferred.await()
                        memories
                    }
                } else if (perception.risk == SafetyRisk.SELF_HARM || toolOutcome != null) {
                    emptyList()
                } else {
                    memoryGateway.recall(text, perception)
                }
            emit(AgentEvent.MemoryRecalled(recalled.size))

            val routeDecision = route
            routeDecision?.let { decision ->
                Diagnostics.info(
                    "agent.route",
                    mapOf(
                        "trace" to turnId.take(16),
                        "intent" to decision.intent.name,
                        "tool" to (decision.tool?.id ?: "-"),
                        "skills" to decision.skillIds.joinToString(",").ifBlank { "-" },
                        "confidence" to decision.confidence.toString(),
                    ),
                )
            }
            if (routeDecision?.tool != null && toolOutcome == null) {
                if (routeDecision.tool == RoutedTool.TIMER) {
                    // 模型只给原文里的时间片段，绝对时刻仍由裁决层算；解析不了就问。
                    val timer = routeDecision.timer
                    val draft = if (timer == null) {
                        ReminderDraft(origin = ReminderOrigin.LLM)
                    } else {
                        val parsed = ReminderSlotParser.parseTime(timer.timeExpr, ReminderOrigin.LLM)
                        parsed
                            ?.copy(label = timer.label ?: parsed.label, origin = ReminderOrigin.LLM)
                            ?: ReminderDraft(label = timer.label, origin = ReminderOrigin.LLM)
                    }
                    when (
                        val reminderTurn = resolveReminderDraft(
                            draft = draft,
                            replace = null,
                            sessionId = sessionId,
                            turnId = turnId,
                            working = working,
                            previousState = previousState,
                            perception = perception,
                            userText = text,
                            emitEvent = { event -> emit(event) },
                        )
                    ) {
                        is ReminderTurn.Armed -> toolOutcome = reminderTurn.outcome
                        ReminderTurn.Answered -> return@flow
                        ReminderTurn.None -> Unit
                    }
                } else {
                    emit(AgentEvent.PhaseChanged(AgentPhase.TOOLING))
                    // 第二道闸：即使分类器给了工具，也要确认它归属的技能现在是开着的。
                    // 第一道闸在 RoutePrompt 里（关掉的工具不进菜单），这里是兜底。
                    toolOutcome = executeRoutedTool(routeDecision, text, userMessage.id, enabledSkillIds)
                }
                toolOutcome?.let { outcome -> recordToolAudit(sessionId, outcome) }
            }

            val effectiveSkills = if (routeDecision == null) {
                skills
            } else {
                mergeRoutedSkills(skills, routeDecision, enabledSkillIds)
            }
            effectiveSkills
                .filter { selection -> skills.none { it.manifest.id == selection.manifest.id } }
                .forEach { selection ->
                    emit(AgentEvent.SkillActivated(selection.manifest.id, selection.manifest.name))
                    recordSkillAudit(sessionId, selection)
                }

            // 分类的意图比关键词可靠时，才覆盖规则感知；情绪与风险永远以规则为准。
            val effectivePerception = if (routeDecision != null &&
                routeDecision.confidence >= INTENT_OVERRIDE_THRESHOLD
            ) {
                perception.copy(intent = routeDecision.intent)
            } else {
                perception
            }

            emit(AgentEvent.PhaseChanged(AgentPhase.PLANNING))
            val basePlan = policyPlanner.plan(effectivePerception, recalled, previousState, growth)
            val plan = basePlan.copy(
                // 条数还要受长度档位约束：20 字的档位拆成两条只会更碎。
                bubbles = minOf(
                    ReplyRhythmPlanner.bubbles(
                        RhythmSignals(
                            risk = effectivePerception.risk,
                            intent = effectivePerception.intent,
                            emotion = effectivePerception.emotion,
                            emotionIntensity = effectivePerception.emotionIntensity,
                            hasToolOutcome = toolOutcome != null,
                            previousUserMessagesWithin10s = recentUserMessages(
                                working = working,
                                nowMillis = now,
                                excludeId = userMessage.id,
                            ),
                            intimacy = previousState.intimacy,
                            textLength = text.length,
                        ),
                    ),
                    basePlan.length.maxBubbles,
                ),
                // 有工具回执时不贴贴纸：结果交给卡片，这时候卖萌会冲掉正事。
                maxStickers = if (toolOutcome != null) 0 else basePlan.maxStickers,
            )
            emit(AgentEvent.TurnStarted(turnId, plannedBubbles = plan.bubbles))
            Diagnostics.info(
                "agent.plan",
                mapOf(
                    "trace" to turnId.take(16),
                    "strategy" to plan.strategy.name,
                    "length" to plan.length.name,
                    "minChars" to plan.minChars.toString(),
                    "maxChars" to plan.maxChars.toString(),
                    "bubbles" to plan.bubbles.toString(),
                    "stickers" to plan.maxStickers.toString(),
                    "useMemories" to plan.useMemories.toString(),
                ),
            )
            // 只发图没打字时没有可抽取的字：别让占位文本变成一条假记忆。
            val memoryCandidates = if (caption.isNotEmpty()) {
                extractor.extract(caption, persona.name)
            } else {
                emptyList()
            }
            val usableIntentions = if (plan.useMemories) {
                intentionMiner?.usableFor(text, effectivePerception.keywords.toSet()) ?: emptyList()
            } else {
                emptyList()
            }
            val prompt = promptBuilder.build(
                persona = persona,
                state = previousState,
                memories = if (plan.useMemories) recalled else emptyList(),
                working = working.snapshot(),
                plan = plan,
                perception = effectivePerception,
                pendingFacts = memoryCandidates.map { it.content },
                toolOutcome = toolOutcome,
                skills = effectiveSkills,
                intentions = usableIntentions,
                nowMillis = now,
                imageDataUrl = image?.dataUrl,
                traceId = turnId,
                sessionId = sessionId,
                growth = growth,
                digest = runCatching { memoryGateway.digest(sessionId) }.getOrNull(),
                activeReminders = runCatching { activeReminderLines(sessionId) }.getOrDefault(emptyList()),
            )
            // 只做观测，失败不影响对话本身。
            promptCacheMeter?.let { meter -> runCatching { meter.record(sessionId, prompt) } }
            Diagnostics.info(
                "agent.prompt",
                mapOf(
                    "trace" to turnId.take(16),
                    "promptChars" to (
                        prompt.system.length + prompt.messages.sumOf { it.content.length }
                        ).toString(),
                    "messages" to prompt.messages.size.toString(),
                ),
            )

            emit(AgentEvent.PhaseChanged(AgentPhase.GENERATING))
            emit(AgentEvent.BubbleStarted(turnId, 0))
            val parser = BurstParser(
                maxBubbles = plan.bubbles,
                // 计划分多条时才允许按句号软切，否则一条回复会被切成碎句。
                softSplit = plan.bubbles > 1,
            )
            // 贴纸标记在气泡分隔符之前摘掉：标记漏进正文会显示成一串乱码。
            // 这一轮不让贴时 maxStickers=0，解析器仍然会吃掉标记，只是不产出贴纸。
            val stickerParser = StickerParser(maxStickers = plan.maxStickers)
            val bubbles = mutableListOf<String>()
            val stickers = mutableListOf<String>()
            var streamingIndex = 0
            var usedLocalFallback = false

            // 气泡边界只由解析器决定：分隔符跨 chunk 时不能提前吐字，
            // 否则 "[[b" 会漏进正文，用户会看到一串乱码再被吞掉。
            suspend fun drain(events: List<BurstParser.Event>) {
                for (event in events) {
                    when (event) {
                        is BurstParser.Event.Delta -> {
                            if (event.index != streamingIndex) {
                                // 两条之间留一口气：挤在一起像一次刷新出来的，不像连发。
                                delay(INTER_BUBBLE_DELAY_MS.random())
                                streamingIndex = event.index
                                emit(AgentEvent.BubbleStarted(turnId, event.index))
                            }
                            emit(AgentEvent.Delta(turnId, event.index, event.text))
                        }

                        is BurstParser.Event.BubbleEnd -> bubbles += event.text
                    }
                }
            }

            suspend fun drainStickers(events: List<StickerParser.Event>) {
                for (event in events) {
                    when (event) {
                        is StickerParser.Event.Text -> drain(parser.feed(event.text))
                        is StickerParser.Event.Sticker -> stickers += event.id
                    }
                }
            }

            if (!languageModel.isConfigured) {
                // 能走到这里的只有高风险输入：用校验器里的安全模板兜底，不发网络请求。
                val safety = validator.safeFallback(persona, plan, effectivePerception)
                emitLocalDeltas(safety) { emit(AgentEvent.Delta(turnId, 0, it)) }
                bubbles += safety
                usedLocalFallback = true
            } else {
                try {
                    languageModel.stream(prompt, temperature = 0.85f).collect { chunk ->
                        drainStickers(stickerParser.feed(chunk))
                    }
                    drainStickers(stickerParser.finish())
                    drain(parser.finish())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 闹钟已经排上了：模型失败也要把回执卡亮出来，
                    // 否则用户只看到报错，不知道提醒其实已经设好。
                    toolOutcome?.let { outcome ->
                        try {
                            presentToolCard(sessionId, turnId, outcome) { event -> emit(event) }
                        } catch (cardError: CancellationException) {
                            throw cardError
                        } catch (_: Exception) {
                            // 卡片落库失败不能掩盖真正的模型错误。
                        }
                    }
                    // 以前这里会退回本地模板，让人以为模型还在；
                    // 现在只保留线上模式，失败就把原因说清楚，不伪造回复。
                    emit(
                        AgentEvent.Failed(
                            e.message?.takeIf { it.isNotBlank() }
                                ?: "模型没接上，检查一下网络或 Key 再试。",
                        ),
                    )
                    return@flow
                }
            }

            emit(AgentEvent.PhaseChanged(AgentPhase.VALIDATING))
            // 校验按整轮算：逐条卡字数会放过"每条都刚好不超"的啰嗦回复。
            var finalBubbles = bubbles.filter { it.isNotBlank() }
            val firstValidation = validator.validate(finalBubbles.joinToString("\n"), persona, plan)
            if (!firstValidation.passed) {
                val repaired = if (languageModel.isConfigured && !usedLocalFallback) {
                    runCatching {
                        languageModel.complete(
                            promptBuilder.buildRepair(
                                persona = persona,
                                plan = plan,
                                draft = finalBubbles.joinToString("\n"),
                                issues = firstValidation.issues,
                                userText = text,
                                traceId = "$turnId-repair",
                                sessionId = sessionId,
                            ),
                            temperature = 0.4f,
                        )
                    }.getOrNull()
                } else {
                    null
                }
                // 重写回来的文本不经过流式解析，标记要在这里摘掉，
                // 否则 "[[s:hug]]" 会直接落进正文。
                val repairedClean = repaired?.let { raw ->
                    val (clean, ids) = StickerParser.extract(raw.trim(), plan.maxStickers)
                    stickers += ids
                    clean
                }
                val repairedValidation = repairedClean?.let { validator.validate(it, persona, plan) }
                finalBubbles = if (repairedClean != null && repairedValidation?.passed == true) {
                    // 重写后的文本可能没带分隔符，按同一套解析再拆一次。
                    splitBubbles(repairedClean, plan.bubbles)
                } else {
                    usedLocalFallback = true
                    listOf(validator.safeFallback(persona, plan, effectivePerception))
                }
            }
            if (finalBubbles.isEmpty()) {
                usedLocalFallback = true
                finalBubbles = listOf(validator.safeFallback(persona, plan, effectivePerception))
            }
            Diagnostics.info(
                "agent.validation",
                mapOf(
                    "trace" to turnId.take(16),
                    "passed" to firstValidation.passed.toString(),
                    "issues" to firstValidation.issues.size.toString(),
                    "bubbles" to finalBubbles.size.toString(),
                    "fallback" to usedLocalFallback.toString(),
                ),
            )
            // 降级成模板时不能带贴纸：那句话不是模型自己写的，配一张表情包会很怪。
            val finalStickers = if (usedLocalFallback) emptyList() else stickers.take(plan.maxStickers)

            emit(AgentEvent.PhaseChanged(AgentPhase.ACTING))
            // 整轮校验通过后才落库：中途被打断时一条气泡都不留，
            // 不会出现"说了半句就断在那儿"的残缺记录。
            // createdAt 按序号递增，同一毫秒内落库也能保持气泡顺序。
            val committed = finalBubbles.mapIndexed { index, bubbleText ->
                val message = ChatMessages.text(
                    id = Ids.newId("m"),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    text = bubbleText,
                    createdAt = now + index,
                    turnId = turnId,
                    burstIndex = index,
                )
                conversationRepository.appendMessage(message)
                working.append(message)
                message
            }
            // 贴纸排在话后面：先说清楚，再递一个表情——和真人发消息的顺序一致。
            val committedStickers = finalStickers.mapIndexed { index, stickerId ->
                val message = ChatMessages.sticker(
                    id = Ids.newId("m"),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    stickerId = stickerId,
                    createdAt = now + finalBubbles.size + index,
                    turnId = turnId,
                    burstIndex = finalBubbles.size + index,
                )
                conversationRepository.appendMessage(message)
                working.append(message)
                message
            }

            personaRepository.saveState(relationship.next(previousState, effectivePerception, text, now))

            committed.forEach { message -> emit(AgentEvent.BubbleCommitted(message)) }
            committedStickers.forEach { message -> emit(AgentEvent.StickerCommitted(message)) }
            // 气泡说完再贴卡片：顺序变成「用户 → 她说的话 → 回执卡」，
            // 和真实聊天里"先应一声，再递单据"一致。
            toolOutcome?.let { outcome ->
                presentToolCard(sessionId, turnId, outcome) { event -> emit(event) }
            }
            emit(AgentEvent.PhaseChanged(AgentPhase.DONE))
            Diagnostics.info(
                "agent.turn.done",
                mapOf(
                    "trace" to turnId.take(16),
                    "durationMs" to (time.nowMillis() - turnStartedAt).toString(),
                    "bubbles" to finalBubbles.size.toString(),
                    "chars" to finalBubbles.sumOf { it.length }.toString(),
                    "stickers" to finalStickers.size.toString(),
                    "recalled" to recalled.size.toString(),
                    "fallback" to usedLocalFallback.toString(),
                ),
            )
            emit(
                AgentEvent.TurnCompleted(
                    turnId = turnId,
                    recalledCount = recalled.size,
                    usedLocalFallback = usedLocalFallback,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.error(
                "agent.turn.failed",
                e,
                mapOf(
                    "trace" to (traceTurnId?.take(16) ?: "-"),
                    "durationMs" to (time.nowMillis() - turnStartedAt).toString(),
                ),
            )
            emit(AgentEvent.Failed(e.message?.takeIf { it.isNotBlank() } ?: "刚才没接稳，再试一次？"))
        } finally {
            gate.unlock()
        }
    }

    override suspend fun consolidate(sessionId: String): ConsolidationOutcome =
        consolidator.consolidate(sessionId)

    override suspend fun confirmCalendarEvent(
        sessionId: String,
        draft: CalendarEventDraft,
    ): ToolExecution {
        val executor = toolExecutor
            ?: return ToolExecution(false, "这台设备暂时不支持日历写入", ToolKind.CALENDAR_WRITE)
        val outcome = runCatching { executor.createCalendarEvent(draft) }
            .getOrElse { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "写入日历失败",
                    kind = ToolKind.CALENDAR_WRITE,
                )
            }
        recordActionAudit(sessionId, AgentAuditType.ACTION_CONFIRMED, outcome.success)
        // 结果由卡片呈现：ViewModel 会把待确认卡改成成功/失败，不再补一条文字回执。
        return outcome
    }

    override suspend fun cancelCalendarEvent(sessionId: String, draft: CalendarEventDraft) {
        recordActionAudit(sessionId, AgentAuditType.ACTION_CANCELLED, success = true)
        // 卡片状态由 ViewModel 改成「已取消」。
    }

    override suspend fun cancelTimer(notificationId: Int): Boolean =
        runCatching { toolExecutor?.cancelTimer(notificationId) ?: false }.getOrDefault(false)

    private suspend fun completeDirectReply(
        sessionId: String,
        turnId: String,
        userText: String,
        working: WorkingMemory,
        previousState: DynamicState,
        perception: PerceptionResult,
        reply: String,
        confirmation: CalendarEventDraft?,
        emitEvent: suspend (AgentEvent) -> Unit,
    ) {
        emitEvent(AgentEvent.PhaseChanged(AgentPhase.PLANNING))
        // 直出回复永远是单条：这句话是我们自己写的，不经过模型，也就不做连发。
        emitEvent(AgentEvent.TurnStarted(turnId, plannedBubbles = 1))
        emitEvent(AgentEvent.PhaseChanged(AgentPhase.GENERATING))
        emitEvent(AgentEvent.BubbleStarted(turnId, 0))
        emitEvent(AgentEvent.PhaseChanged(AgentPhase.ACTING))
        val assistantMessage = ChatMessages.text(
            id = Ids.newId("m"),
            sessionId = sessionId,
            role = MessageRole.ASSISTANT,
            text = reply,
            createdAt = time.nowMillis(),
            turnId = turnId,
        )
        conversationRepository.appendMessage(assistantMessage)
        working.append(assistantMessage)
        personaRepository.saveState(relationship.next(previousState, perception, userText))
        val cardMessage = confirmation?.let { draft ->
            val message = ChatMessages.card(
                id = Ids.newId("m"),
                sessionId = sessionId,
                payload = ActionCardFactory.calendarPending(draft, time.nowMillis()),
                createdAt = time.nowMillis(),
                turnId = turnId,
            )
            conversationRepository.appendMessage(message)
            message
        }
        emitEvent(AgentEvent.BubbleCommitted(assistantMessage))
        if (cardMessage != null) {
            emitEvent(AgentEvent.ActionCardCommitted(cardMessage))
        }
        if (confirmation != null) {
            emitEvent(AgentEvent.ConfirmationRequired(confirmation, reply, cardMessage?.id))
        }
        emitEvent(AgentEvent.PhaseChanged(AgentPhase.DONE))
        emitEvent(
            AgentEvent.TurnCompleted(
                turnId = turnId,
                recalledCount = 0,
                usedLocalFallback = true,
            ),
        )
    }

    /**
     * 端侧动作的凭据：P1 只有倒计时进卡片，日历写入走 HITL 卡片。
     * 卡片不进工作记忆——它是界面元素，不是对话内容。
     */
    private suspend fun presentToolCard(
        sessionId: String,
        turnId: String,
        outcome: ToolExecution,
        emitEvent: suspend (AgentEvent) -> Unit,
    ) {
        if (outcome.kind != ToolKind.TIMER) return
        val message = ChatMessages.card(
            id = Ids.newId("m"),
            sessionId = sessionId,
            payload = ActionCardFactory.timer(outcome, time.nowMillis()),
            createdAt = time.nowMillis(),
            turnId = turnId,
        )
        conversationRepository.appendMessage(message)
        emitEvent(AgentEvent.ActionCardCommitted(message))
    }

    private suspend fun recordActionAudit(
        sessionId: String,
        type: AgentAuditType,
        success: Boolean,
    ) {
        val repository = auditRepository ?: return
        runCatching {
            repository.record(
                AgentAuditEntry(
                    id = Ids.newId("audit"),
                    type = type,
                    toolId = CALENDAR_WRITE_TOOL_ID,
                    detail = if (type == AgentAuditType.ACTION_CONFIRMED && !success) "failed" else null,
                    success = success,
                    createdAt = time.nowMillis(),
                    sessionId = sessionId,
                ),
            )
        }
    }

    /** 调试会话 reset 时清掉进程内工作记忆，避免下一轮还带着旧上下文。 */
    suspend fun clearWorkingMemory() {
        workingMutex.withLock { workingMemories.clear() }
    }

    private suspend fun obtainWorkingMemory(sessionId: String): WorkingMemory =
        workingMutex.withLock {
            workingMemories[sessionId]?.let { return@withLock it }
            val memory = WorkingMemory()
            val history = conversationRepository.messagesFor(
                sessionId = sessionId,
                limit = ContextBudget.MAX_WORKING_TURNS * 2,
            )
            memory.hydrate(history)
            if (workingMemories.size >= MAX_CACHED_SESSIONS) {
                workingMemories.remove(workingMemories.keys.firstOrNull())
            }
            workingMemories[sessionId] = memory
            memory
        }

    /**
     * 提醒入口：规则先出槽位，裁决层决定"排 / 问 / 拒"。
     *
     * 两个关键状态：
     * - 上一轮问过、这一轮是回答 → 合并槽位再裁决；
     * - 没有 pending，但用户在改已有的提醒 → 先算新时间，再替换旧卡。
     */
    private suspend fun handleReminderTurn(
        sessionId: String,
        userText: String,
        turnId: String,
        working: WorkingMemory,
        previousState: DynamicState,
        perception: PerceptionResult,
        emitEvent: suspend (AgentEvent) -> Unit,
    ): ReminderTurn {
        val now = time.nowMillis()
        val pending = pendingFor(sessionId, now)

        if (pending != null) {
            if (ReminderSlotParser.hasCancelIntent(userText) || userText.trim() == "取消") {
                clearPendingReminder(sessionId)
                directReply(
                    sessionId = sessionId,
                    turnId = turnId,
                    userText = userText,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    reply = "好，不设了。",
                    emitEvent = emitEvent,
                )
                return ReminderTurn.Answered
            }

            val answer = ReminderSlotParser.parseAnswer(userText)
            if (answer == null) {
                val request = ReminderSlotParser.parseRequest(userText)
                if (request == null) {
                    // 用户换话题了：旧问题作废，别让几天前的草稿突然落地。
                    clearPendingReminder(sessionId)
                    return ReminderTurn.None
                }
                return resolveReminderDraft(
                    draft = request,
                    replace = null,
                    sessionId = sessionId,
                    turnId = turnId,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    userText = userText,
                    emitEvent = emitEvent,
                )
            }

            val replace = pending.replaceMessageId?.let { messageId ->
                conversationRepository.messageById(messageId)?.let(::toActiveTimerCard)
            }
            return resolveReminderDraft(
                draft = ReminderSlotParser.merge(pending.draft, answer),
                replace = replace,
                sessionId = sessionId,
                turnId = turnId,
                working = working,
                previousState = previousState,
                perception = perception,
                userText = userText,
                emitEvent = emitEvent,
            )
        }

        val request = ReminderSlotParser.parseRequest(userText)
        if (request != null) {
            return resolveReminderDraft(
                draft = request,
                replace = null,
                sessionId = sessionId,
                turnId = turnId,
                working = working,
                previousState = previousState,
                perception = perception,
                userText = userText,
                emitEvent = emitEvent,
            )
        }

        // 「取消提醒」没带 pending 时，撤掉还挂着的那一个。
        if (ReminderSlotParser.hasCancelIntent(userText)) {
            val active = findActiveTimerCards(sessionId, label = null).lastOrNull()
            if (active != null) {
                cancelTimerCard(active)
                directReply(
                    sessionId = sessionId,
                    turnId = turnId,
                    userText = userText,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    reply = "好，撤掉了。",
                    emitEvent = emitEvent,
                )
                return ReminderTurn.Answered
            }
        }

        // 「不对，改成两点」：没有提醒词也要接住。
        if (ReminderSlotParser.isCorrection(userText)) {
            val answer = ReminderSlotParser.parseAnswer(userText) ?: return ReminderTurn.None
            val active = findActiveTimerCards(sessionId, label = null).lastOrNull()
                ?: return ReminderTurn.None
            return resolveReminderDraft(
                draft = answer.copy(label = answer.label ?: active.label),
                replace = active,
                sessionId = sessionId,
                turnId = turnId,
                working = working,
                previousState = previousState,
                perception = perception,
                userText = userText,
                emitEvent = emitEvent,
            )
        }

        return ReminderTurn.None
    }

    private suspend fun resolveReminderDraft(
        draft: ReminderDraft,
        replace: ActiveTimerCard?,
        sessionId: String,
        turnId: String,
        working: WorkingMemory,
        previousState: DynamicState,
        perception: PerceptionResult,
        userText: String,
        emitEvent: suspend (AgentEvent) -> Unit,
    ): ReminderTurn {
        val now = time.nowMillis()
        return when (val resolution = ReminderResolver.resolve(draft, now, reminderZone)) {
            is ReminderResolution.Arm -> {
                emitEvent(AgentEvent.PhaseChanged(AgentPhase.TOOLING))
                val outcome = executeTimerAt(resolution.triggerAt, resolution.label)
                clearPendingReminder(sessionId)
                if (outcome.success) {
                    replaceActiveTimer(
                        sessionId = sessionId,
                        explicit = replace,
                        label = resolution.label,
                        newTriggerAt = resolution.triggerAt,
                        newNotificationId = (outcome.data as? ToolData.Timer)?.notificationId,
                    )
                }
                ReminderTurn.Armed(outcome)
            }

            is ReminderResolution.Ask -> {
                // 只记草稿、只问，不落闹钟——这是整条链路最关键的一步。
                pendingReminderGuard.withLock {
                    pendingReminders[sessionId] = PendingReminder(
                        draft = resolution.draft,
                        askedAt = now,
                        replaceMessageId = replace?.message?.id,
                    )
                }
                directReply(
                    sessionId = sessionId,
                    turnId = turnId,
                    userText = userText,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    reply = resolution.question,
                    emitEvent = emitEvent,
                )
                ReminderTurn.Answered
            }

            is ReminderResolution.Reject -> {
                clearPendingReminder(sessionId)
                directReply(
                    sessionId = sessionId,
                    turnId = turnId,
                    userText = userText,
                    working = working,
                    previousState = previousState,
                    perception = perception,
                    reply = resolution.reason,
                    emitEvent = emitEvent,
                )
                ReminderTurn.Answered
            }
        }
    }

    private suspend fun directReply(
        sessionId: String,
        turnId: String,
        userText: String,
        working: WorkingMemory,
        previousState: DynamicState,
        perception: PerceptionResult,
        reply: String,
        emitEvent: suspend (AgentEvent) -> Unit,
    ) {
        completeDirectReply(
            sessionId = sessionId,
            turnId = turnId,
            userText = userText,
            working = working,
            previousState = previousState,
            perception = perception,
            reply = reply,
            confirmation = null,
            emitEvent = emitEvent,
        )
    }

    private suspend fun executeTimerAt(triggerAt: Long, label: String?): ToolExecution {
        val executor = toolExecutor
            ?: return ToolExecution(false, "这台设备暂时不支持计时器", ToolKind.TIMER)
        return runCatching { executor.setTimerAt(triggerAt, label) }
            .getOrElse { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "计时器设置失败",
                    kind = ToolKind.TIMER,
                )
            }
    }

    private suspend fun pendingFor(sessionId: String, now: Long): PendingReminder? =
        pendingReminderGuard.withLock {
            val stored = pendingReminders[sessionId]
            if (stored != null && now - stored.askedAt > PENDING_REMINDER_TTL_MS) {
                pendingReminders.remove(sessionId)
                null
            } else {
                stored
            }
        }

    private suspend fun clearPendingReminder(sessionId: String) {
        pendingReminderGuard.withLock { pendingReminders.remove(sessionId) }
    }

    private suspend fun findActiveTimerCards(
        sessionId: String,
        label: String?,
    ): List<ActiveTimerCard> {
        val wanted = label?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return runCatching {
            conversationRepository.messagesFor(sessionId, REMINDER_CARD_SCAN_LIMIT)
                .mapNotNull(::toActiveTimerCard)
                .filter { card -> wanted == null || card.label?.trim()?.lowercase() == wanted }
        }.getOrDefault(emptyList())
    }

    private fun toActiveTimerCard(message: ChatMessage): ActiveTimerCard? {
        val payload = MessageProjection.actionCard(message) ?: return null
        if (payload.kind != ActionCardKind.TIMER) return null
        if (!payload.actions.contains(CardAction.CANCEL_TIMER)) return null
        val notificationId = payload.refId?.toIntOrNull() ?: return null
        return ActiveTimerCard(message, notificationId, payload.subject)
    }

    /** 同一事项只保留一个活闹钟：先排上新的，再撤旧的并改卡。 */
    private suspend fun replaceActiveTimer(
        sessionId: String,
        explicit: ActiveTimerCard?,
        label: String?,
        newTriggerAt: Long,
        newNotificationId: Int?,
    ) {
        // 没有事项名的新提醒不能"匹配所有"——那会把别的提醒一起撤掉。
        val cards = when {
            explicit != null -> listOf(explicit)
            label.isNullOrBlank() -> emptyList()
            else -> findActiveTimerCards(sessionId, label)
        }.filter { it.notificationId != newNotificationId }
        if (cards.isEmpty()) return
        val newText = CalendarWriteIntentParser.formatClockTime(newTriggerAt, time.nowMillis(), reminderZone)
        cards.forEach { card ->
            runCatching { toolExecutor?.cancelTimer(card.notificationId) }
            val payload = MessageProjection.actionCard(card.message) ?: return@forEach
            val updated = payload.copy(
                state = ActionCardState.CANCELLED,
                title = "换成 $newText 了",
                actions = emptyList(),
                countdownText = null,
                failureReason = null,
                nextStep = null,
            )
            runCatching {
                conversationRepository.updateMessage(ChatMessages.withCard(card.message, updated))
            }
        }
    }

    private suspend fun cancelTimerCard(card: ActiveTimerCard) {
        runCatching { toolExecutor?.cancelTimer(card.notificationId) }
        val payload = MessageProjection.actionCard(card.message) ?: return
        val updated = payload.copy(
            state = ActionCardState.CANCELLED,
            title = "好，撤掉了",
            actions = emptyList(),
            countdownText = null,
            failureReason = null,
            nextStep = null,
        )
        runCatching {
            conversationRepository.updateMessage(ChatMessages.withCard(card.message, updated))
        }
    }

    /** 给 prompt 用：还挂着的提醒，让模型知道哪些事已经排上了，别重复排、也别假装排了。 */
    private suspend fun activeReminderLines(sessionId: String): List<String> =
        findActiveTimerCards(sessionId, label = null)
            .mapNotNull { card ->
                val payload = MessageProjection.actionCard(card.message) ?: return@mapNotNull null
                val subject = payload.subject?.takeIf { it.isNotBlank() } ?: "提醒"
                val timeText = payload.timeText?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                "$subject：$timeText"
            }
            .distinct()
            .take(MAX_ACTIVE_REMINDERS_IN_PROMPT)

    private suspend fun recordSkillAudit(sessionId: String, selection: SkillSelection) {
        val repository = auditRepository ?: return
        val detail = "${(selection.score * 100).toInt()}% · ${selection.reason}"
        runCatching {
            repository.record(
                AgentAuditEntry(
                    id = Ids.newId("audit"),
                    type = AgentAuditType.SKILL_ACTIVATED,
                    skillId = selection.manifest.id,
                    skillName = selection.manifest.name,
                    detail = detail,
                    success = true,
                    createdAt = time.nowMillis(),
                    sessionId = sessionId,
                ),
            )
        }
    }

    private suspend fun recordToolAudit(sessionId: String, outcome: ToolExecution) {
        val repository = auditRepository ?: return
        val toolId = when (outcome.kind) {
            ToolKind.TIMER -> "timer"
            ToolKind.CALENDAR_QUERY -> "calendar.query"
            ToolKind.DAILY_REVIEW -> "review.today"
            ToolKind.CALENDAR_WRITE -> "calendar.write"
            ToolKind.INSIGHT -> "insight.summary"
            ToolKind.NOTIFICATION -> "notification.summary"
            ToolKind.GENERIC -> "tool"
        }
        val detail = if (outcome.success) "success" else outcome.message.take(80)
        runCatching {
            repository.record(
                AgentAuditEntry(
                    id = Ids.newId("audit"),
                    type = AgentAuditType.TOOL_EXECUTED,
                    toolId = toolId,
                    detail = detail,
                    success = outcome.success,
                    createdAt = time.nowMillis(),
                    sessionId = sessionId,
                ),
            )
        }
    }

    private suspend fun executeDailyReview(
        service: DailyReviewService,
        excludeMessageId: String,
    ): ToolExecution = runCatching { service.build(excludeMessageId) }
        .fold(
            onSuccess = { ToolExecution(true, it, ToolKind.DAILY_REVIEW) },
            onFailure = { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "回顾生成失败",
                    kind = ToolKind.DAILY_REVIEW,
                )
            },
        )

    private suspend fun executeCalendar(range: CalendarRange): ToolExecution {
        val executor = toolExecutor
            ?: return ToolExecution(false, "这台设备暂时不支持日历", ToolKind.CALENDAR_QUERY)
        return runCatching { executor.queryCalendar(range) }
            .getOrElse { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "读取日历失败",
                    kind = ToolKind.CALENDAR_QUERY,
                )
            }
    }

    /** 分类器给的技能只补充 prompt，不改变规则已经决定的执行路径。 */
    private fun mergeRoutedSkills(
        existing: List<SkillSelection>,
        route: RouteDecision,
        enabledSkillIds: Set<String>?,
    ): List<SkillSelection> {
        val known = existing.map { it.manifest.id }.toSet()
        val extra = route.skillIds
            .filter { it !in known }
            .mapNotNull { id ->
                BuiltInSkills.all.firstOrNull { skill ->
                    skill.id == id &&
                        (enabledSkillIds?.contains(id) ?: skill.enabledByDefault)
                }
            }
            .map { skill -> SkillSelection(manifest = skill, score = route.confidence, reason = "llm") }
        return (existing + extra).take(ContextBudget.MAX_ACTIVE_SKILLS)
    }

    /**
     * 只执行分类器白名单里的工具。写日历不在这里——那必须走规则解析 + 用户确认。
     *
     * 执行前还要过一道技能开关：用户关掉「日程管家」之后，日程查询就不该再跑。
     * 静默跳过而不是报错——这一轮会退化成普通对话，比弹一句"该技能已关闭"更像人。
     */
    private suspend fun executeRoutedTool(
        route: RouteDecision,
        text: String,
        userMessageId: String,
        enabledSkillIds: Set<String>?,
    ): ToolExecution? {
        val tool = route.tool ?: return null
        if (!RoutedToolPolicy.isEnabled(tool, enabledSkillIds)) {
            Diagnostics.info(
                "agent.tool.skipped",
                mapOf("tool" to tool.id, "reason" to "skill_disabled"),
            )
            return null
        }
        return when (tool) {
            // 提醒必须先过 ReminderResolver；分类器只能在主流程里给 timeExpr。
            RoutedTool.TIMER -> null

            RoutedTool.CALENDAR_QUERY -> executeCalendar(
                CalendarIntentParser.parse(text, time.nowMillis()) ?: todayRange(),
            )

            RoutedTool.DAILY_REVIEW -> dailyReviewService?.let { service ->
                executeDailyReview(service, userMessageId)
            }

            RoutedTool.INSIGHT -> executeInsight()

            RoutedTool.NOTIFICATION -> executeNotificationDigest()
        }
    }

    private suspend fun executeNotificationDigest(): ToolExecution {
        val executor = toolExecutor
            ?: return ToolExecution(false, "这台设备暂时读不到通知摘要", ToolKind.NOTIFICATION)
        return runCatching { executor.notificationDigest() }
            .getOrElse { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "读取通知摘要失败",
                    kind = ToolKind.NOTIFICATION,
                )
            }
    }

    private suspend fun executeInsight(): ToolExecution {
        val executor = toolExecutor
            ?: return ToolExecution(false, "这台设备暂时读不到生活观察", ToolKind.INSIGHT)
        return runCatching { executor.lifeObservations() }
            .getOrElse { error ->
                ToolExecution(
                    success = false,
                    message = error.message?.takeIf { it.isNotBlank() } ?: "读取生活观察失败",
                    kind = ToolKind.INSIGHT,
                )
            }
    }

    private fun todayRange(): CalendarRange {
        val zone = TimeZone.currentSystemDefault()
        val today = Instant.fromEpochMilliseconds(time.nowMillis()).toLocalDateTime(zone).date
        return CalendarRange(
            startMillis = today.atStartOfDayIn(zone).toEpochMilliseconds(),
            endMillis = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds(),
            label = "今天",
        )
    }

    private suspend fun ensureSessionTitle(sessionId: String, text: String) {
        val session = conversationRepository.latestSession() ?: return
        if (session.id != sessionId) return
        if (session.title.isBlank() || session.title == DEFAULT_SESSION_TITLE) {
            conversationRepository.renameSession(sessionId, text.take(14))
        }
    }

    private suspend fun emitLocalDeltas(
        text: String,
        emit: suspend (String) -> Unit,
    ) {
        text.chunked(LOCAL_CHUNK_SIZE).forEach { chunk ->
            emit(chunk)
            delay(LOCAL_CHUNK_DELAY_MS)
        }
    }

    /**
     * 用户刚刚连着发了几条（不含当前这条）。
     * 连发说明对方在赶时间或者情绪上头，这时候一条一条回会像复读机，合并成一条更稳。
     */
    private fun recentUserMessages(
        working: WorkingMemory,
        nowMillis: Long,
        excludeId: String,
    ): Int = working.snapshot().count { message ->
        message.role == MessageRole.USER &&
            message.id != excludeId &&
            nowMillis - message.createdAt in 0..BURST_MERGE_WINDOW_MS
    }

    /** 重写后的文本可能没带分隔符，按同一套规则再拆一次；拆不出来就当成一条。 */
    private fun splitBubbles(text: String, maxBubbles: Int): List<String> {
        val parser = BurstParser(maxBubbles = maxBubbles, softSplit = maxBubbles > 1)
        val pieces = (parser.feed(text) + parser.finish())
            .filterIsInstance<BurstParser.Event.BubbleEnd>()
            .map { it.text }
            .filter { it.isNotBlank() }
        return pieces.ifEmpty { listOfNotNull(text.takeIf { it.isNotBlank() }) }
    }

    private companion object {
        const val CALENDAR_WRITE_SKILL_ID = "calendar_write"
        const val CALENDAR_WRITE_TOOL_ID = "calendar.write"
        const val DEFAULT_SESSION_TITLE = "新的对话"

        /** 只发图不打字时，给感知/路由用的占位正文；不会落进消息内容。 */
        const val IMAGE_ONLY_TEXT = "（对方发来一张图片）"
        const val MAX_CACHED_SESSIONS = 8
        const val LOCAL_CHUNK_SIZE = 4
        const val LOCAL_CHUNK_DELAY_MS = 18L

        /** 连发之间的停顿：短于 300ms 像一次刷新，长于 800ms 像卡住。 */
        val INTER_BUBBLE_DELAY_MS = 300L..800L

        /** 用户连续发消息的合并窗口：10 秒内的下一条算同一次表达。 */
        const val BURST_MERGE_WINDOW_MS = 10_000L

        /** 只有分类足够确定时才覆盖规则意图，避免一次误判改变整轮策略。 */
        const val INTENT_OVERRIDE_THRESHOLD = 0.7f

        /** 待澄清提醒只活这么一会儿；用户换话题后不该被几天前的草稿伏击。 */
        const val PENDING_REMINDER_TTL_MS = 10 * 60 * 1000L

        /** 找活跃提醒卡只扫最近这些消息，避免每轮全表扫。 */
        const val REMINDER_CARD_SCAN_LIMIT = 200
        const val MAX_ACTIVE_REMINDERS_IN_PROMPT = 5
    }
}
