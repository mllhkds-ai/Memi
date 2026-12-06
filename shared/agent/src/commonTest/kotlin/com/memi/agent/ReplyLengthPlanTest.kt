package com.memi.agent

import com.memi.agent.generation.PromptBuilder
import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.planning.ReplyLength
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.MessageRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplyLengthPlanTest {

    // 抖动会改变档位，所以这里的 planner 钉死在中位（不抖）；
    // 抖动本身在下面单独测，两边分开才不会互相干扰。
    private val planner = PolicyPlanner { NEUTRAL_VARIANCE }
    private val state = DynamicState()

    private fun perception(
        intent: Intent = Intent.SMALL_TALK,
        emotion: Emotion = Emotion.NEUTRAL,
        intensity: Float = 0.3f,
        risk: SafetyRisk = SafetyRisk.NONE,
        text: String = "今天还好",
    ) = PerceptionResult(
        intent = intent,
        emotion = emotion,
        emotionIntensity = intensity,
        keywords = emptySet(),
        risk = risk,
        rawText = text,
    )

    @Test
    fun greetingUsesTerse() {
        val plan = planner.plan(perception(intent = Intent.GREETING), emptyList(), state)

        assertEquals(ReplyStrategy.GREET_BACK, plan.strategy)
        assertEquals(ReplyLength.TERSE, plan.length)
        assertEquals(30, plan.maxChars)
        assertEquals(2, plan.minChars)
        assertEquals(2, plan.maxSentences)
        // 30 字拆成两条只会更碎，所以这一档锁死一条。
        assertEquals(1, plan.length.maxBubbles)
    }

    @Test
    fun farewellUsesTerse() {
        val plan = planner.plan(perception(intent = Intent.FAREWELL), emptyList(), state)

        assertEquals(ReplyLength.TERSE, plan.length)
    }

    @Test
    fun shortSmallTalkUsesTerse() {
        val plan = planner.plan(perception(text = "嗯嗯"), emptyList(), state)

        assertEquals(ReplyStrategy.CASUAL, plan.strategy)
        assertEquals(ReplyLength.TERSE, plan.length)
    }

    @Test
    fun longShareUsesExpanded() {
        val longText = "今天路过一家很小的旧书店，老板在门口晒太阳，我在里面站了很久，最后只买了一本旧诗集。" +
            "回来的路上一直在想那种安静的感觉，像是小时候放学以后不想回家的那种心情，很奇妙。"
        val plan = planner.plan(perception(text = longText), emptyList(), state)

        assertEquals(ReplyStrategy.CASUAL, plan.strategy)
        assertEquals(ReplyLength.EXPANDED, plan.length)
        assertEquals(200, plan.maxChars)
        assertEquals(30, plan.minChars)
    }

    @Test
    fun comfortUsesExpanded() {
        val plan = planner.plan(
            perception(
                emotion = Emotion.SADNESS,
                intensity = 0.8f,
                text = "今天真的好累，什么都不想做",
            ),
            emptyList(),
            state,
        )

        assertEquals(ReplyStrategy.COMFORT, plan.strategy)
        assertEquals(ReplyLength.EXPANDED, plan.length)
    }

    @Test
    fun questionUsesBrief() {
        val plan = planner.plan(
            perception(intent = Intent.QUESTION, text = "明天几点开会来着"),
            emptyList(),
            state,
        )

        assertEquals(ReplyStrategy.ANSWER, plan.strategy)
        assertEquals(ReplyLength.BRIEF, plan.length)
        assertEquals(90, plan.maxChars)
    }

    @Test
    fun safetyKeepsItsOwnSentenceBudget() {
        val plan = planner.plan(
            perception(risk = SafetyRisk.SELF_HARM, text = "我不想活了"),
            emptyList(),
            state,
        )

        assertEquals(ReplyStrategy.SAFETY_SUPPORT, plan.strategy)
        // 安全场景不跟着 BRIEF 收到 3 句，策略本身要 4 句。
        assertEquals(4, plan.maxSentences)
    }

    @Test
    fun validatorRejectsOverlongForTerse() {
        val plan = ReplyPlan(
            strategy = ReplyStrategy.CASUAL,
            directive = "",
            maxSentences = 2,
            useMemories = false,
            length = ReplyLength.TERSE,
        )
        val result = PersonaValidator().validate(
            text = "今天".repeat(30),
            persona = DefaultPersona.create(),
            plan = plan,
        )

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.contains("篇幅过长") })
    }

    @Test
    fun validatorAcceptsWithinBriefBudget() {
        val plan = ReplyPlan(
            strategy = ReplyStrategy.CASUAL,
            directive = "",
            maxSentences = 3,
            useMemories = false,
            length = ReplyLength.BRIEF,
        )
        val result = PersonaValidator().validate(
            text = "今天".repeat(20),
            persona = DefaultPersona.create(),
            plan = plan,
        )

        assertTrue(result.passed)
    }

    @Test
    fun promptCarriesTheTierInstruction() {
        val plan = ReplyPlan(
            strategy = ReplyStrategy.CASUAL,
            directive = "自然接话",
            maxSentences = 2,
            useMemories = false,
            length = ReplyLength.TERSE,
        )
        val prompt = PromptBuilder().build(
            persona = DefaultPersona.create(),
            state = state,
            memories = emptyList(),
            working = listOf(
                ChatMessages.text("m1", "s1", MessageRole.USER, "在吗", 1L),
            ),
            plan = plan,
            perception = perception(),
            nowMillis = 1L,
        )
        val context = prompt.messages.first { it.content.startsWith("<本轮上下文>") }.content

        // 三百条盲审说明了长度就是「像不像人」的头号变量：≤15 字通过 99%，51–80 字只有 21%。
        // 所以指令里给的是「典型字数」，上限只是不许超过，不是要求够到。
        assertTrue(context.contains("一两句"))
        assertTrue(context.contains("区间不是任务"))
    }

    // ---------- 抖动：同一句话不该每轮都回一样长 ----------

    @Test
    fun varianceCanShortenBelowTheBaseline() {
        val always = PolicyPlanner { 0f }
        val plan = always.plan(
            perception(text = "今天在公司楼下买了个饭团，味道还行"),
            emptyList(),
            state,
        )

        // 闲聊本来走 BRIEF，抖到更短一档：这种日常话回三十字也说得过去。
        assertEquals(ReplyLength.TERSE, plan.length)
        assertEquals(30, plan.maxChars)
    }

    @Test
    fun varianceNeverShortensAnswersOrRecall() {
        // 答案和记忆片段需要地方放，压成十五字只能丢掉一半信息。
        val always = PolicyPlanner { 0f }
        val answer = always.plan(
            perception(intent = Intent.QUESTION, text = "明天几点开会来着"),
            emptyList(),
            state,
        )

        assertEquals(ReplyStrategy.ANSWER, answer.strategy)
        assertEquals(ReplyLength.BRIEF, answer.length)
    }

    @Test
    fun varianceCanExpandAboveTheBaseline() {
        val always = PolicyPlanner { 0.99f }
        val plan = always.plan(perception(intent = Intent.QUESTION, text = "明天几点开会来着"), emptyList(), state)

        assertEquals(ReplyLength.EXPANDED, plan.length)
    }

    @Test
    fun varianceNeverShortensTheSafetyReply() {
        // 危机场景的字数是被内容决定的：抖成更短就会把求助信息压成一句口号。
        val always = PolicyPlanner { 0f }
        val plan = always.plan(
            perception(risk = SafetyRisk.SELF_HARM, text = "我不想活了"),
            emptyList(),
            state,
        )

        assertEquals(ReplyLength.EXPANDED, plan.length)
        assertEquals(4, plan.maxSentences)
    }

    @Test
    fun sameInputCanProduceDifferentTiers() {
        // 用一串确定值模拟多轮：只要出现过不止一档，就说明不再"每轮一个样"。
        val rolls = listOf(0.05f, 0.5f, 0.95f, 0.5f)
        var index = 0
        val planner = PolicyPlanner { rolls[index++ % rolls.size] }

        val tiers = rolls.indices.map {
            planner.plan(perception(text = "今天还好"), emptyList(), state).length
        }

        assertTrue(tiers.distinct().size >= 2)
    }

    // ---------- 贴纸：想表达才贴，不是每轮都贴 ----------

    private fun stickerPlanner(roll: Float) = PolicyPlanner(
        variance = { NEUTRAL_VARIANCE },
        stickerRoll = { roll },
    )

    @Test
    fun safetyTurnNeverGetsASticker() {
        // 那种时候一张贴纸会显得轻浮，对方要的是被认真对待。
        val plan = stickerPlanner(0f).plan(
            perception(risk = SafetyRisk.SELF_HARM, text = "我不想活了"),
            emptyList(),
            state,
        )

        assertEquals(0, plan.maxStickers)
    }

    @Test
    fun medicalTurnNeverGetsASticker() {
        val plan = stickerPlanner(0f).plan(
            perception(risk = SafetyRisk.MEDICAL, text = "医生说可能是这个病"),
            emptyList(),
            state,
        )

        assertEquals(0, plan.maxStickers)
    }

    @Test
    fun celebratingTurnCanGetOneSticker() {
        val plan = stickerPlanner(0f).plan(
            perception(emotion = Emotion.JOY, intensity = 0.8f, text = "我升职了！"),
            emptyList(),
            DynamicState(intimacy = 60),
        )

        assertEquals(ReplyStrategy.CELEBRATE, plan.strategy)
        assertEquals(1, plan.maxStickers)
    }

    @Test
    fun answeringTurnRarelyGetsASticker() {
        // 问事的时候贴表情包像在敷衍：概率压得很低，但不是绝对禁止。
        assertEquals(
            0,
            stickerPlanner(0.5f).plan(
                perception(intent = Intent.QUESTION, text = "明天几点开会来着"),
                emptyList(),
                DynamicState(intimacy = 60),
            ).maxStickers,
        )
    }

    @Test
    fun strangersGetFewerStickersThanCloseOnes() {
        // 刚认识就发表情包显得突兀：同一个随机值，关系近才会贴。
        // 庆祝档基础概率 0.6，陌生人打四折（0.24），熟人全额（0.6）；
        // 取 0.25 正好落在两者之间。
        val text = "今天好开心啊"
        val stranger = stickerPlanner(0.25f).plan(
            perception(emotion = Emotion.JOY, intensity = 0.8f, text = text),
            emptyList(),
            DynamicState(intimacy = 0),
        )
        val close = stickerPlanner(0.25f).plan(
            perception(emotion = Emotion.JOY, intensity = 0.8f, text = text),
            emptyList(),
            DynamicState(intimacy = 60),
        )

        assertEquals(0, stranger.maxStickers)
        assertEquals(1, close.maxStickers)
    }

    @Test
    fun stickerRollAboveTheChanceMeansNoSticker() {
        val plan = stickerPlanner(0.99f).plan(
            perception(emotion = Emotion.JOY, intensity = 0.8f, text = "我升职了！"),
            emptyList(),
            DynamicState(intimacy = 60),
        )

        assertEquals(0, plan.maxStickers)
    }

    // ---------- 策略指令不能自己教三段式 ----------

    /**
     * 每轮的「你更想先做到」会原样进提示词。
     *
     * 静态人设里刚禁掉「先共情、再评论、最后抛问题」，如果这里的指令还在写
     * 「先接住情绪，再轻轻问一句」，模型就会照着做——提示词自相矛盾时，
     * 模型听的是离它更近的那一句。这两处必须一起改。
     */
    @Test
    fun strategyDirectivesDoNotPrescribeTheFormula() {
        val planner = PolicyPlanner { NEUTRAL_VARIANCE }
        val cases = listOf(
            perception(
                emotion = Emotion.SADNESS,
                intensity = 0.8f,
                text = "今天真的好累，什么都不想做",
            ),
            perception(intent = Intent.QUESTION, text = "明天几点开会来着"),
            perception(text = "今天在公司楼下买了个饭团，味道还行"),
        )
        val formulaic = listOf("先接住情绪", "再轻轻问一句", "再抛回一个小问题", "再补一句必要的追问")

        cases.forEach { input ->
            val directive = planner.plan(input, emptyList(), DynamicState(intimacy = 60)).directive
            formulaic.forEach { banned ->
                assertFalse(
                    directive.contains(banned),
                    "指令里不能又教「$banned」：$directive",
                )
            }
        }
    }

    /**
     * 危机那一档的指令里不能出现现成的台词。
     *
     * 上一版写的是「先让对方知道你听见了」，模型就真的每条危机回复都从「我听见了」开头。
     * 五条回复五个同款开场，摆在一起就是机读的——这是 persona-loop 说的
     * 「你写进人设的每一句原话，都会变成她的台词」。
     */
    @Test
    fun safetyDirectiveDoesNotHandHerALine() {
        val directive = PolicyPlanner { NEUTRAL_VARIANCE }
            .plan(perception(risk = SafetyRisk.SELF_HARM, text = "我不想活了"), emptyList(), DynamicState())
            .directive

        assertFalse(directive.contains("我听见了"), "别把开场白写进指令：$directive")
        assertTrue(directive.contains("第一句每次都要不一样"), "要说清楚换说法这件事")
        assertTrue(directive.contains("12356"))
    }
}
