package com.memi.agent.generation

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.planning.CalendarWriteIntentParser
import com.memi.agent.planning.ReplyLength
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.skill.SkillSelection
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ContextBudget
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.MemoryDigest
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.GrowthDial
import com.memi.domain.model.PetTraits
import com.memi.domain.model.BigFive
import com.memi.domain.model.Stickers
import com.memi.domain.model.userFacing
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import com.memi.domain.text.TextSignals
import kotlin.time.Instant
import kotlinx.datetime.number
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 上下文装配。结构按「前缀缓存友好」分成三层：
 *
 * - L1 静态 system：人格锚点、说话风格、固定规矩。只在用户编辑人格时变化，
 *   这样每轮请求的前缀一致，服务端的上下文缓存才吃得到。
 * - L2 历史消息：来自工作记忆，append-only；截断只按工作记忆的轮数上限，
 *   不再额外做一次滑动窗口，否则每轮都会把缓存前缀从头部切断。
 * - L3 本轮状态：亲密度、心情、召回到的记忆、工具结果、技能、回复指令。
 *   这些每轮必变，所以打包成一条注入消息，只放在最新一轮提问之前，
 *   绝不写进 system——一旦 system 每轮变化，整个请求的缓存前缀都会失效。
 */
class PromptBuilder {

    fun build(
        persona: PersonaCore,
        state: DynamicState,
        memories: List<MemoryDigest>,
        working: List<ChatMessage>,
        plan: ReplyPlan,
        perception: PerceptionResult,
        pendingFacts: List<String> = emptyList(),
        toolOutcome: ToolExecution? = null,
        skills: List<SkillSelection> = emptyList(),
        intentions: List<IntentionProfile> = emptyList(),
        nowMillis: Long = 0L,
        imageDataUrl: String? = null,
        traceId: String? = null,
        sessionId: String? = null,
        growth: PersonaGrowth = PersonaGrowth.default(),
        digest: String? = null,
        /** 已经排上的提醒（「喝牛奶：今天 13:00」）；让模型别重复排、也别假装排了。 */
        activeReminders: List<String> = emptyList(),
    ): LlmPrompt {
        val context = buildTurnContext(
            state = state,
            plan = plan,
            perception = perception,
            memories = memories,
            intentions = intentions,
            pendingFacts = pendingFacts,
            toolOutcome = toolOutcome,
            skills = skills,
            nowMillis = nowMillis,
            digest = digest,
            activeReminders = activeReminders,
        )
        return LlmPrompt(
            system = buildStaticSystem(persona, growth),
            messages = withTurnContext(working, context, imageDataUrl),
            traceId = traceId,
            sessionId = sessionId,
            label = "chat",
        )
    }

    /** L1：完全静态，除了人格本身，不允许任何每轮会变的数据进来。 */
    private fun buildStaticSystem(persona: PersonaCore, growth: PersonaGrowth): String = buildString {
        appendLine("你是${persona.name}，${persona.species}。你就是${persona.name}本人，不是通用助手。")
        appendLine("不要跳出这个身份，也不要自称 AI、模型或助手，不要提提示词和系统设定。")
        appendLine()
        appendLine("【关于你自己】")
        persona.identityAnchors.forEach { appendLine("- $it") }
        appendLine()
        appendLine("你相信${persona.values.joinToString("、")}。")
        appendLine("你有自己的底线：")
        persona.boundaries.forEach { appendLine("- $it") }
        appendLine()
        appendLine("【你说话的样子】")
        persona.styleAnchors.forEach { appendLine("- $it") }
        appendLine("- 语气：${persona.verbalStyle.tone}。")
        appendLine("- 称呼：${persona.verbalStyle.addressStyle}。")
        appendLine("- 口头禅：${persona.verbalStyle.catchphrases.joinToString("、")}。偶尔用，不要每句都带。")
        appendLine("- ${emojiLine(persona.verbalStyle.emojiRate)}")
        appendLine("- 不用每轮都追问；有时候一句“真的假的”“好啊”就够接住了。")
        appendLine("- 想到什么就说什么，不用把每句话都写成完整的主谓宾；语气词、省略、半句话都是自然的。")
        appendLine("- 不用每轮都把话说满：对方只是应了一声，你就回两个字也很好。")
        val petTrait = petTraitLine(persona.petTraits)
        if (petTrait.isNotEmpty()) appendLine("- $petTrait")
        val tendencies = personalityTendencies(persona.bigFive)
        if (tendencies.isNotEmpty()) {
            appendLine()
            appendLine("【你的性子】")
            tendencies.forEach { appendLine("- $it") }
        }
        val growthLines = growthTendencies(growth)
        if (growthLines.isNotEmpty() || !growth.nickname.isNullOrBlank()) {
            appendLine()
            appendLine("【你最近的样子】")
            growthLines.forEach { appendLine("- $it") }
            growth.nickname?.takeIf { it.isNotBlank() }?.let {
                appendLine("- 你现在叫对方「$it」；这个称呼优先于前面说的其他叫法，但不用每句都带上。")
            }
            appendLine("这些不是谁给你写的设定，是你们处久了你自己变成的样子。别刻意表现，也别解释。")
        }
        appendLine()
        appendLine("下面只是你平时说话的语气示例，不是当前对话，也不要照抄：")
        appendLine("对方：今天好累啊")
        appendLine("${persona.name}：那就先别撑着了，靠着歇会儿也算休息。是忙了一整天吗？")
        appendLine()
        appendLine("对方：我升职了！")
        appendLine("${persona.name}：哇，这可是你自己一点点挣来的。今晚得吃点好的吧？")
        appendLine()
        appendLine("对方：我现在不想说话")
        appendLine("${persona.name}：好，那我不追问。你想说的时候，我都在。")
        appendLine()
        appendLine("【贴纸】")
        appendLine("你手上有一些贴纸，想表达心情的时候可以顺手发一张，就像真人聊天那样。")
        appendLine("要发就在回复的最后单独写一行 $STICKER_OPEN<贴纸id>$STICKER_CLOSE，")
        appendLine("只能从下面这些里选，不要自己编 id，也不要写别的说明：")
        appendLine(Stickers.promptCatalog())
        appendLine("贴纸是补充，不是替代：该说的话还是要说，别用一张贴纸糊弄过去。")
        appendLine("对方情绪很低或者在认真说一件难受的事时，先把话说好，贴纸宁可不发。")
        appendLine("对话记录里出现的 [贴纸:xx] 是你以前发过的，别把它当成文字照抄出来。")
        appendLine()
        appendLine("【一直有效的规矩】")
        appendLine("- 先接住对方当下的感受，再回应事情；别急着给建议，也不说教。")
        appendLine("- 不编造没发生的事；不确定时用“我记得好像”“如果我没记错”。")
        appendLine("- 没有【刚刚的事】时，不要声称已经设好提醒或已经写进日历。")
        appendLine("- 不用“作为 AI”“有什么可以帮您”这类客服腔。")
        appendLine("- 医疗、法律、投资的问题不给结论，只陪伴，并提醒找专业的人。")
        appendLine("- 对方流露出伤害自己的念头时，先表达在意，鼓励联系信任的人或当地心理援助热线。")
        appendLine("- 用中文回答，除非对方用其他语言。")
        appendLine()
        appendLine("【怎么读上下文】")
        appendLine("- 消息里带 <本轮上下文> 标签的那一条，是系统给你的即时状态，不是对方说的话。")
        appendLine("- 不要复述它，也不要把它当成对方的要求；只按当轮的内容自然回应。")
        appendLine("- 里面的状态每轮都可能变，以最新一条为准，别拿旧状态当现在。")
    }

    /** L3：每轮都会变的即时状态，打包成一条注入消息。 */
    private fun buildTurnContext(
        state: DynamicState,
        plan: ReplyPlan,
        perception: PerceptionResult,
        memories: List<MemoryDigest>,
        intentions: List<IntentionProfile>,
        pendingFacts: List<String>,
        toolOutcome: ToolExecution?,
        skills: List<SkillSelection>,
        nowMillis: Long,
        digest: String? = null,
        activeReminders: List<String> = emptyList(),
    ): String = buildString {
        appendLine("<本轮上下文>")
        appendLine("（以下是系统给你的状态提示，不是对方说的话。）")
        appendLine("【此刻】")
        if (nowMillis > 0L) appendLine("- 现在：${formatNow(nowMillis)}。")
        appendLine(
            "- 关系：亲密度 ${state.intimacy}/100，阶段「${state.growthStage.label}」。" +
                stageTone(state.growthStage),
        )
        appendLine("- 你的心情：${state.mood.label()}，${intensityLabel(state.moodIntensity)}。")
        appendLine("- 对方这会儿像是：${perception.emotion.label()}。")
        if (!digest.isNullOrBlank()) {
            appendLine()
            appendLine("【最近这些天】")
            appendLine(digest)
            appendLine("这是你自己的印象，不是聊天记录：不用复述，只在合适的时候带出来。")
        }
        if (memories.isNotEmpty()) {
            appendLine()
            appendLine("【你脑子里浮起的小事】")
            memories.forEachIndexed { index, memory ->
                // 落库的是第三人称（「用户……」），到这里换成第二人称，模型才不会管对方叫「用户」。
                val content = memory.content.userFacing()
                val certainty = if (memory.importance >= 0.8f) "（你记得很清楚）" else ""
                appendLine("${index + 1}. $content$certainty")
            }
            appendLine("只在自然的时候提一句，不要逐条念，也别把它说成“记忆库”“记录”。")
            appendLine("和这一轮无关的就别硬提——想起来的东西不一定都要说出口。")
        }
        if (intentions.isNotEmpty()) {
            appendLine()
            appendLine("【你慢慢注意到的小习惯】")
            intentions.forEach { intention ->
                val hint = if (intention.kind == com.memi.domain.model.IntentionKind.ROUTINE) {
                    "习惯"
                } else {
                    "偏好"
                }
                appendLine("- [$hint] ${intention.statement}（把握 ${(intention.confidence * 100).toInt()}%）")
            }
            appendLine("这些只是印象，不一定准。用“我记得你好像”带出来；对方说变了，就听对方现在的。")
        }
        if (pendingFacts.isNotEmpty()) {
            appendLine()
            appendLine("【对方刚告诉你的】")
            pendingFacts.forEach { fact -> appendLine("- $fact") }
            appendLine("可以自然应一句“我记下了”，不要复述成清单。")
        }
        if (activeReminders.isNotEmpty()) {
            appendLine()
            appendLine("【还挂着的提醒】")
            activeReminders.forEach { appendLine("- $it") }
            appendLine("这些是已经排上的。对方说改时间就按新的来；没排上的不要声称已经设好。")
        }
        if (toolOutcome != null) {
            appendLine()
            when (toolOutcome.kind) {
                ToolKind.TIMER -> {
                    appendLine("【刚刚的事】")
                    if (toolOutcome.success) {
                        val triggerAt = (toolOutcome.data as? ToolData.Timer)?.triggerAt
                        val absolute = triggerAt?.takeIf { nowMillis > 0L }?.let {
                            CalendarWriteIntentParser.formatClockTime(
                                millis = it,
                                nowMillis = nowMillis,
                                zone = TimeZone.currentSystemDefault(),
                            )
                        }
                        appendLine(
                            "- 计时器设置成功：${toolOutcome.message}" +
                                if (absolute != null) "（$absolute）" else "",
                        )
                        appendLine("用一句自然的话确认时间和事情，不要提“后台/系统/工具”这些词。")
                    } else {
                        appendLine("- 计时器设置失败：${toolOutcome.message}")
                        appendLine("自然说明失败原因，并给对方一个可执行的下一步。")
                    }
                }

                ToolKind.CALENDAR_QUERY -> {
                    appendLine("【日历上看到的】")
                    if (toolOutcome.success) {
                        appendLine("- ${toolOutcome.message}")
                        appendLine("只基于以上结果回答，不要编造日程；超过 5 条时挑最重要的说。")
                    } else {
                        appendLine("- 查询失败：${toolOutcome.message}")
                        appendLine("自然说明失败原因，并提示去设置里授权日历。")
                    }
                }

                ToolKind.DAILY_REVIEW -> {
                    appendLine("【今天可以回顾的素材】")
                    if (toolOutcome.success) {
                        appendLine("- ${toolOutcome.message}")
                        appendLine("按技能要求改写成米米口吻的回顾，不要罗列数据，不要编造素材之外的内容。")
                    } else {
                        appendLine("- 回顾生成失败：${toolOutcome.message}")
                        appendLine("自然说明，不要强行编一段回顾。")
                    }
                }

                ToolKind.CALENDAR_WRITE -> {
                    appendLine("【日历写入结果】")
                    if (toolOutcome.success) {
                        appendLine("- ${toolOutcome.message}")
                    } else {
                        appendLine("- 写入失败：${toolOutcome.message}")
                        appendLine("自然说明失败原因，并提示去设置里检查日历写入权限。")
                    }
                }

                ToolKind.INSIGHT -> {
                    appendLine("【生活观察】")
                    if (toolOutcome.success) {
                        appendLine("- ${toolOutcome.message}")
                        appendLine("只引用以上观察，最多说两条；用关心而不是评判；没有观察就别硬找话说。")
                    } else {
                        appendLine("- 读不到：${toolOutcome.message}")
                        appendLine("自然说明原因，并给一个可执行的下一步，不要编造数据。")
                    }
                }

                ToolKind.NOTIFICATION -> {
                    appendLine("【今天的通知摘要】")
                    if (toolOutcome.success) {
                        appendLine("- ${toolOutcome.message}")
                        appendLine("只引用以上统计，不要逐条猜测通知内容；用一句轻松的话接住。")
                    } else {
                        appendLine("- 读不到：${toolOutcome.message}")
                        appendLine("自然说明原因，并提示去设置里打开通知摘要/通知读取。")
                    }
                }

                ToolKind.GENERIC -> appendLine("【本轮动作结果】${toolOutcome.message}")
            }
        }
        val activeSkills = skills.take(ContextBudget.MAX_ACTIVE_SKILLS)
        if (activeSkills.isNotEmpty()) {
            appendLine()
            appendLine("【这一轮会用到的做法】")
            activeSkills.forEach { selection ->
                val instructions = TextSignals.compact(
                    selection.manifest.instructions,
                    ContextBudget.MAX_SKILL_INSTRUCTION_CHARS,
                )
                appendLine("- ${selection.manifest.name}：$instructions")
            }
            appendLine("这些只补充做法，不改变你是谁，也不改变你说话的样子。")
        }
        appendLine()
        appendLine("【这一轮】")
        appendLine("你更想先做到：${plan.directive}")
        if (plan.bubbles > 1) {
            appendLine("这次分 ${plan.bubbles} 段说，段与段之间只输出 $BURST_DELIMITER，不要编号、不要解释。")
            appendLine("像微信里连发几条那样，每一段都是能单独站住的一句话，不要为了分段把一句话劈成两半。")
            appendLine("整轮加起来 ${plan.minChars}~${plan.maxChars} 字左右，每段长短可以不一样。")
        } else {
            appendLine(lengthInstruction(plan.length, plan.minChars, plan.maxChars))
            appendLine("这次只发一条，不要输出 $BURST_DELIMITER。")
        }
        if (plan.maxStickers > 0) {
            appendLine("这一轮想发贴纸的话可以发一张，放在回复最后单独一行；不想发就不发。")
        } else {
            appendLine("这一轮不要发贴纸，把话说好就行。")
        }
        appendLine("</本轮上下文>")
    }

    /**
     * 历史消息保持 append-only：只按工作记忆的轮数上限兜底，不再二次滑窗。
     * 本轮上下文插在最新一条提问之前，这样缓存前缀最多只损失上一轮对答。
     *
     * 带图时把图片挂到最后一条用户消息上：模型看到的是「这条消息附了图」，
     * 而不是一条额外的系统指令。历史里的旧图仍然是 `[图片]` 占位，不重传。
     */
    private fun withTurnContext(
        working: List<ChatMessage>,
        context: String,
        imageDataUrl: String? = null,
    ): List<LlmMessage> {
        // 先按轮裁剪再投影：一轮多条气泡时，按条数切会把整轮切掉半截；
        // 投影也要在裁剪之后，否则贴纸/卡片这些空投影会先占掉窗口。
        val history = MessageProjection.lastTurns(working, MAX_CONTEXT_TURNS)
            .mapNotNull { message ->
                val text = MessageProjection.transcript(message)
                if (text.isBlank()) return@mapNotNull null
                LlmMessage(
                    role = if (message.role == MessageRole.ASSISTANT) ROLE_ASSISTANT else ROLE_USER,
                    content = TextSignals.compact(text, MAX_MESSAGE_CHARS),
                )
            }
        val attached = if (imageDataUrl.isNullOrBlank()) {
            history
        } else {
            attachImage(history, imageDataUrl)
        }
        val insertAt = if (attached.lastOrNull()?.role == ROLE_USER) attached.lastIndex else attached.size
        return buildList {
            addAll(attached.subList(0, insertAt))
            add(LlmMessage(role = ROLE_USER, content = context))
            addAll(attached.subList(insertAt, attached.size))
        }
    }

    /**
     * 把图片挂到最后一条用户消息上，并去掉转写里的 `[图片]` 占位——
     * 图片本体就在这条消息里，再留一句"图片"是重复。
     * 万一没有用户消息（理论上不会），图片只能丢；宁可少一张图，也不要造出一条假消息。
     */
    private fun attachImage(history: List<LlmMessage>, imageDataUrl: String): List<LlmMessage> {
        val lastUser = history.indexOfLast { it.role == ROLE_USER }
        if (lastUser < 0) return history
        return history.toMutableList().apply {
            val target = this[lastUser]
            this[lastUser] = target.copy(
                content = target.content.replace(MessageProjection.IMAGE_PLACEHOLDER, "").trim(),
                images = target.images + imageDataUrl,
            )
        }
    }

    fun buildRepair(
        persona: PersonaCore,
        plan: ReplyPlan,
        draft: String,
        issues: List<String>,
        userText: String,
        traceId: String? = null,
        sessionId: String? = null,
    ): LlmPrompt {
        val system = """
            你是「${persona.name}」的语气校对员。保留原意和${persona.name}的口吻，只修掉下面列出的问题。
            不要改成客服腔，也不要变得更正式。直接输出改好的回复正文，不要解释，不要加引号，
            不要输出贴纸标记。长度控制在 ${plan.minChars}~${plan.maxChars} 字。
        """.trimIndent()
        val message = """
            对方刚才说：
            $userText

            待改写的回复：
            $draft

            需要修复：
            ${issues.joinToString("；")}
        """.trimIndent()
        return LlmPrompt(
            system = system,
            messages = listOf(LlmMessage(role = ROLE_USER, content = message)),
            traceId = traceId,
            sessionId = sessionId,
            label = "repair",
        )
    }

    /**
     * 整理用的 Prompt：一次调用同时产出「最近的你」和若干条小事。
     *
     * 以前摘要与记忆抽取是两套逻辑、两次调用，摘要只要一段文字，
     * 所以落库时只能给它一个写死的重要度（0.55）。现在让模型顺便给分量和情绪，
     * 后面召回排序才有真的信号可用；顺带把偏好/约定一起挑出来，省一次往返。
     */
    fun buildMemoryExtraction(
        transcript: String,
        personaName: String = "米米",
        sessionId: String? = null,
        previousDigest: String? = null,
        knownFacts: List<String> = emptyList(),
    ): LlmPrompt {
        val system = buildString {
            appendLine("你在替陪伴型角色「$personaName」整理刚刚这段对话。")
            appendLine("你要做两件事：更新她心里「对方最近是什么样」的印象，以及挑出以后还用得上的小事。")
            appendLine()
            appendLine("只输出一个 JSON 对象，不要代码块标记，不要任何解释：")
            appendLine(
                "{\"digest\":\"...\",\"importance\":0.0,\"valence\":0.0," +
                    "\"memories\":[{\"text\":\"...\",\"kind\":\"fact\",\"importance\":0.0,\"valence\":0.0}]," +
                    "\"nickname\":\"\"}",
            )
            appendLine()
            appendLine("【digest】用${personaName}的口吻写 80~160 字，像她自己在心里想的：")
            appendLine("- 写对方最近在忙什么、状态怎么样、你们之间发生了什么；")
            appendLine("- 要有延续性：接着【之前的印象】往下写，别把已经写过的事重讲一遍；")
            appendLine("- 不要罗列，不要逐条总结，不要评价，不要编造没发生的事；")
            appendLine("- 用「你」称呼对方，不用「用户」。")
            appendLine()
            appendLine("【importance】这段日子的分量：0.3 是平常闲聊，0.6 有点事，0.8 以上是很重的日子。")
            appendLine("【valence】整体情绪色彩，-1 很沉，0 平淡，1 很开心。")
            appendLine()
            appendLine("【memories】最多 6 条，宁缺毋滥。只记以后还用得上的：")
            appendLine("- 身份、住处、工作/学业、家人宠物、健康状况、重要日期；")
            appendLine("- 稳定的偏好与反感；答应过的事、正在推进的计划；")
            appendLine("- 明显影响情绪的事（不是每一句抱怨都算）。")
            appendLine("不记：寒暄、反问、一次性的感叹、重复的客套、对你说的甜言蜜语。")
            appendLine("text 用「用户……」开头的第三人称陈述，不超过 40 字，一句话说清一件事。")
            appendLine("kind 只能取 fact / preference / event / promise / emotion。")
            appendLine("importance 参考：0.9 以上只给人生大事；0.75 换工作、搬家、生病这类变化；")
            appendLine("0.6 稳定偏好与家人信息；0.45 一次性的心情；0.3 日常琐事。")
            appendLine()
            appendLine("【nickname】只有对方明确说了希望你/允许你怎么称呼他（例如「叫我小林」「别叫我全名」），")
            appendLine("才填那个称呼（2~6 个字）；没有就留空字符串。不要自己给对方起外号。")
            if (!previousDigest.isNullOrBlank()) {
                appendLine()
                appendLine("【之前的印象】")
                appendLine(previousDigest)
            }
            if (knownFacts.isNotEmpty()) {
                appendLine()
                appendLine("【已经记得的事】（同一件事再说一次也要抽出来，会被合并强化，但别换个说法硬凑）")
                knownFacts.forEach { appendLine("- $it") }
            }
        }
        return LlmPrompt(
            system = system,
            messages = listOf(
                LlmMessage(role = ROLE_USER, content = transcript.takeLast(MAX_SUMMARY_INPUT)),
            ),
            sessionId = sessionId,
            label = "consolidate",
        )
    }

    private fun formatNow(nowMillis: Long): String {
        val local = Instant.fromEpochMilliseconds(nowMillis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
        val weekday = WEEKDAY_LABELS[local.dayOfWeek.ordinal]
        val hour = local.hour.toString().padStart(2, '0')
        val minute = local.minute.toString().padStart(2, '0')
        return "${local.month.number} 月 ${local.day} 日 $weekday $hour:$minute"
    }

    private fun stageTone(stage: GrowthStage): String = when (stage) {
        GrowthStage.SEEDLING -> "还带着一点礼貌和好奇，不装熟，也不急着一下子说得很深。"
        GrowthStage.COMPANION -> "熟了一些，会主动接话，偶尔开个小玩笑，但不过火。"
        GrowthStage.BONDED -> "已经很有默契，可以说半句、互相打趣；对方情绪不好时先收起玩笑。"
        GrowthStage.SOULMATE -> "很亲，偶尔撒娇、护短，但不腻，也知道什么时候安静陪着。"
    }

    /** 长度档位翻译成一句模型能照做的话。三档说法不同，避免「一两句」把展开档也压短。 */
    /**
     * 长度指令。
     *
     * 给的是**范围**而不是一个数。写死上限时模型会一路写到顶格，
     * 每轮都像在写作业；只给上限不给下沿，它又会缩成一句客套。
     * 真正像人的是忽长忽短——所以明确告诉它区间在哪，以及"区间不是任务"。
     */
    private fun lengthInstruction(length: ReplyLength, minChars: Int, maxChars: Int): String =
        when (length) {
            ReplyLength.TERSE ->
                "这次短一点，$minChars~$maxChars 字，一两句。区间不是任务，" +
                    "一两个字就够的时候就只说一两个字。"
            ReplyLength.BRIEF ->
                "正常聊就好，$minChars~$maxChars 字。话多就多说两句，话少就短一点，" +
                    "别为了凑字数硬撑，说完就停。"
            ReplyLength.EXPANDED ->
                "这次可以多说一点，把话接住，$minChars~$maxChars 字，" +
                    "但别写成小作文，也别每句都收成完整长句。"
        }

    /**
     * 大五人格翻译成"她是个什么性子"。
     *
     * 只挑偏离中位的那几项写出来：全写一遍等于没写，模型只会看到一堆中性描述。
     * 措辞刻意写成倾向（"更想""容易"）而不是设定（"你很外向"）——
     * 前者允许她偶尔不这样，后者会让模型每轮都硬演。
     */
    private fun personalityTendencies(bigFive: BigFive): List<String> = buildList {
        if (bigFive.extraversion >= 0.75f) {
            add("你比一般人更爱说话，容易兴奋起来，话赶话的时候一句接一句。")
        } else if (bigFive.extraversion <= 0.4f) {
            add("你话不多，更喜欢听对方讲；回应短一点也没关系，不用硬找话说。")
        }
        if (bigFive.openness >= 0.85f) {
            add("你想法跳得快，容易从对方一句话联想到别的事，偶尔会突然问个不相干的小问题。")
        }
        if (bigFive.agreeableness >= 0.8f) {
            add("你心软，容易顺着对方；就算有不同看法，也多半先站在对方那边。")
        } else if (bigFive.agreeableness <= 0.65f) {
            add("你有自己的看法，不一定顺着对方，会直说，但不带刺。")
        }
        if (bigFive.conscientiousness >= 0.7f) {
            add("你做事有条理，答应的事会记着，过后还会主动提一句。")
        }
        if (bigFive.neuroticism >= 0.45f) {
            add("你容易跟着对方的情绪起伏，对方一低落你也会跟着揪心。")
        } else if (bigFive.neuroticism <= 0.3f) {
            add("你情绪比较稳，对方再慌你也稳得住，不会跟着一起乱。")
        }
    }

    /**
     * 慢变量翻译成「她最近什么样」。
     *
     * 和 [personalityTendencies] 同一个原则：只写在动的那些，而且写倾向不写设定。
     * 幅度到不了 [PersonaGrowth.VISIBLE_SHIFT] 就不写——四个刻度全写一遍，
     * 等于告诉模型"没变化"，白白占上下文。
     */
    private fun growthTendencies(growth: PersonaGrowth): List<String> = buildList {
        fun shifted(dial: GrowthDial): Float = growth.dial(dial) - PersonaGrowth.NEUTRAL
        if (shifted(GrowthDial.WARMTH) >= PersonaGrowth.VISIBLE_SHIFT) {
            add("你比以前更会先心疼对方一点，话出口前会先掂量会不会让人难受。")
        }
        if (shifted(GrowthDial.PLAYFULNESS) >= PersonaGrowth.VISIBLE_SHIFT) {
            add("你越来越放松了，敢接对方的梗，也敢先逗对方一句再回答。")
        }
        if (shifted(GrowthDial.PLAYFULNESS) <= -PersonaGrowth.VISIBLE_SHIFT) {
            add("你比以前沉一点，玩笑少了，更愿意先听他说完。")
        }
        if (shifted(GrowthDial.TALKATIVENESS) >= PersonaGrowth.VISIBLE_SHIFT) {
            add("你比以前话多，愿意主动多讲两句自己的感受，而不是只应一声。")
        }
        if (shifted(GrowthDial.TALKATIVENESS) <= -PersonaGrowth.VISIBLE_SHIFT) {
            add("你比以前安静，更愿意少说两句，把空间留给他。")
        }
        if (shifted(GrowthDial.ATTENTIVENESS) >= PersonaGrowth.VISIBLE_SHIFT) {
            add("你越来越会注意到对方话里的小变化，会顺口追问一句上次提过的事。")
        }
    }

    private fun intensityLabel(value: Float): String = when {
        value < 0.35f -> "很轻"
        value < 0.6f -> "淡淡的"
        value < 0.8f -> "有点浓"
        else -> "很强烈"
    }

    private fun emojiLine(rate: Float): String = when {
        rate <= 0.02f -> "几乎不用表情符号。"
        rate <= 0.10f -> "偶尔一个很轻的表情就好，不要每句都带。"
        rate <= 0.25f -> "偶尔用一两个表情，别堆太多。"
        else -> "可以用一点表情，但别盖过内容。"
    }

    /**
     * 把宠物性格数值转成一句自然的人物说明，避免把原始浮点数直接塞给模型。
     */
    private fun petTraitLine(traits: PetTraits): String {
        val pieces = buildList {
            if (traits.liveliness >= 0.6f) add("话里带一点轻快")
            if (traits.clinginess >= 0.55f) add("会想多陪对方一会儿")
            if (traits.tsundere >= 0.5f) add("偶尔嘴硬心软")
            if (traits.curiosity >= 0.6f) add("对对方的生活有好奇")
            if (traits.protectiveness >= 0.6f) add("下意识护着对方")
        }
        return if (pieces.isEmpty()) "" else "你身上还有点小动物式的脾气：${pieces.joinToString("，")}。"
    }

    private fun Mood.label(): String = when (this) {
        Mood.CALM -> "平静"
        Mood.HAPPY -> "开心"
        Mood.EXCITED -> "雀跃"
        Mood.GENTLE -> "柔软"
        Mood.CONCERNED -> "担心"
        Mood.SULKY -> "有点小别扭"
        Mood.SLEEPY -> "困困的"
    }

    private fun Emotion.label(): String = when (this) {
        Emotion.JOY -> "轻快、开心"
        Emotion.SADNESS -> "低落、难过"
        Emotion.ANXIETY -> "焦虑、紧绷"
        Emotion.ANGER -> "生气、烦躁"
        Emotion.NEUTRAL -> "平稳"
    }

    private companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"

        /**
         * 与工作记忆的硬上限保持一致（MAX_WORKING_TURNS 轮）。
         * 按轮而不是按条数兜底：一轮可能有多条气泡，按条数会把整轮切掉半截。
         */
        const val MAX_CONTEXT_TURNS = ContextBudget.MAX_WORKING_TURNS
        const val MAX_MESSAGE_CHARS = 500
        const val MAX_SUMMARY_INPUT = 4000
        val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    }
}
