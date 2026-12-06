package com.memi.agent

import com.memi.agent.generation.PromptBuilder
import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.planning.ReplyLength
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthMoment
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.MemoryDigest
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaGrowth
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 提示词长相的护栏。
 *
 * 人格与记忆最终都变成一段文字交到模型手上，所以这里盯的是「它读起来像不像人话」：
 * 不能出现 `$personaName的` 这种模板漏写，不能把内部标签（[会话摘要]）漏给模型，
 * 也不能在用户看不见的地方悄悄改变人设。
 */
class PromptShapeTest {

    private val builder = PromptBuilder()

    private fun prompt(
        growth: PersonaGrowth = PersonaGrowth.default(),
        digest: String? = null,
    ) = builder.build(
        persona = DefaultPersona.create(),
        state = DynamicState(
            intimacy = 38,
            growthStage = GrowthStage.COMPANION,
            mood = Mood.GENTLE,
            moodIntensity = 0.55f,
            totalTurns = 60,
        ),
        memories = listOf(
            MemoryDigest(
                id = "m1",
                layer = MemoryLayer.SEMANTIC,
                content = "用户喜欢不加糖的美式",
                importance = 0.82f,
            ),
            MemoryDigest(
                id = "m2",
                layer = MemoryLayer.EPISODIC,
                content = "用户下周要面试",
                importance = 0.6f,
            ),
        ),
        working = listOf(
            ChatMessage(
                id = "u1",
                sessionId = "s1",
                role = MessageRole.USER,
                content = "今天又加班到十点",
                createdAt = 1L,
            ),
        ),
        plan = ReplyPlan(
            strategy = ReplyStrategy.COMFORT,
            directive = "先接住累的感觉",
            maxSentences = 3,
            useMemories = true,
            length = ReplyLength.BRIEF,
        ),
        perception = PerceptionResult(
            intent = Intent.SHARE_FEELING,
            emotion = Emotion.SADNESS,
            emotionIntensity = 0.6f,
            keywords = setOf("加班"),
            risk = SafetyRisk.NONE,
            rawText = "",
        ),
        nowMillis = 1_700_000_000_000L,
        growth = growth,
        digest = digest,
    )

    /** 本轮上下文是插在最新一条提问之前的，不在 messages 末尾。 */
    private fun com.memi.domain.model.LlmPrompt.turnContext(): String =
        messages.first { it.content.contains("<本轮上下文>") }.content

    @Test
    fun memoriesAreSecondPersonAndCarryNoInternalLabel() {
        val prompt = prompt()
        val context = prompt.turnContext()
        assertTrue(context.contains("1. 你喜欢不加糖的美式"), context)
        assertTrue(context.contains("（你记得很清楚）"), "分量高的事应当让她说得笃定些")
        assertFalse(context.contains("用户喜欢"), "不该把「用户」这个称呼喂给模型")
        assertFalse(context.contains("[" + MemoryLayer.SEMANTIC.label + "]"), "内部层级标签不该出现在提示词里")
    }

    @Test
    fun digestIsFramedAsHerOwnImpression() {
        val prompt = prompt(digest = "你这周都在赶项目，嘴上说没事，声音里有点累。")
        val context = prompt.turnContext()
        assertTrue(context.contains("【最近这些天】"))
        assertTrue(context.contains("这是你自己的印象，不是聊天记录"))
    }

    @Test
    fun growthAppearsOnlyWhenSheActuallyGrew() {
        val untouched = prompt()
        assertFalse(untouched.system.contains("【你最近的样子】"), "没长大就别占提示词")

        val grown = prompt(
            growth = PersonaGrowth(
                version = 3,
                warmth = 0.58f,
                playfulness = 0.56f,
                nickname = "小林",
                moments = listOf(GrowthMoment("day:7", 1L, "一周了。")),
            ),
        )
        assertTrue(grown.system.contains("【你最近的样子】"))
        assertTrue(grown.system.contains("更会先心疼对方"))
        assertTrue(grown.system.contains("叫对方「小林」"))
    }

    @Test
    fun extractionPromptAsksForScoresAndStaysStructured() {
        val extraction = builder.buildMemoryExtraction(
            transcript = "用户：我下周三有个面试",
            personaName = "米米",
            previousDigest = "你最近在找工作。",
            knownFacts = listOf("用户住在杭州"),
        )
        assertTrue(extraction.system.contains("【digest】"))
        assertTrue(extraction.system.contains("importance"))
        assertTrue(extraction.system.contains("【之前的印象】"))
        assertTrue(extraction.system.contains("【已经记得的事】"))
        assertTrue(extraction.system.contains("米米"), "角色名要真的插进去")
    }

    // ---------- 人话：人设里写什么，决定她像不像真人 ----------

    /**
     * 口头禅必须带预算。
     *
     * 人设里每列一句原话，模型都会把它当每轮的台词用。三个口头禅不带预算，
     * 换来的就是每轮开头一句「嗯嗯」——单独看没问题，连着读一眼就是演的。
     */
    @Test
    fun catchphrasesComeWithABudget() {
        val system = prompt().system

        assertTrue(system.contains("我记着呢"), "口头禅本身还要在，它是个性的一部分")
        assertTrue(system.contains("大多数回复里一个都不带"), "没有预算的原话会被用到满：$system")
    }

    /**
     * 表情符号也写成可数的预算。
     *
     * 「偶尔用一点」模型接不住，它只会理解成每次都用一点；「大约十条里一条」才有东西对照。
     */
    @Test
    fun emojiRuleIsCountable() {
        val system = prompt().system

        assertTrue(system.contains("十条回复里一条"), "表情预算要能数：$system")
    }

    /**
     * 禁掉的东西要给替代方案。
     *
     * 只说「不要反问」的时候，说话的冲动还在，模型会就近找个替代品——
     * 于是从「你呢？」换成「那你觉得呢？」，一样假。
     */
    @Test
    fun prohibitionsCarryAReplacement() {
        val system = prompt().system

        assertTrue(system.contains("不要每句都反问"), "先点名要禁的动作")
        assertTrue(system.contains("这确实挺烦的"), "安慰模板要配一句人真的会说的话")
        assertTrue(system.contains("这个我不熟"), "不懂的时候要给一句能说出口的话")
    }

    /**
     * 提示词自己不能还在教三段式。
     *
     * 原来那句「先接住对方当下的感受，再回应事情」正是要禁的模板：
     * 照着写，每轮都是「共情 → 评论 → 抛问题」。
     */
    @Test
    fun thePromptDoesNotPrescribeTheFormulaItForbids() {
        val system = prompt().system

        assertFalse(system.contains("先接住对方当下的感受"), "不能一边禁三段式一边教三段式")
        assertTrue(system.contains("不要每次都「先共情，再评论，最后抛个问题」"))
    }

    /**
     * 示例对话负责让人找到语感，不负责提供台词。
     *
     * 写得越漂亮，越会被原样说上几百遍——所以示例本身要平淡，而且必须写明别照抄。
     */
    @Test
    fun exampleRepliesStayPlainAndMarkedAsNonQuotable() {
        val system = prompt().system

        assertTrue(system.contains("不是当前对话"))
        assertTrue(system.contains("别照抄这几句"))
        // 示例里不该再出现原来那种一句三个分句、结尾还带反问的写法。
        assertFalse(system.contains("靠着歇会儿也算休息"))
    }

    /**
     * 被认真问「你是不是 AI」时不能否认。
     *
     * 原来只写了「不要自称 AI」——模型把这句话读成「否认自己是 AI」，
     * 于是对认真发问的人说「不是，我是某某」。那既违反她自己的底线，
     * 也是在对用户说假话。所以禁止「自称」和「承认真相」必须分开写。
     */
    @Test
    fun identityStaysInVoiceButDoesNotDenyWhatSheIs() {
        val system = prompt().system

        assertTrue(system.contains("不要否认"), "被认真问到时要说实话：$system")
        assertTrue(system.contains("你不是人"), "得写清楚她不是人，不是含糊带过")
        assertFalse(system.contains("也不要自称 AI"), "只写「不要自称」会被读成「可以否认」")
    }

    /**
     * 反模板不能反成「把对方的难受说小」。
     *
     * 盲审把「骂就骂了，谁还没被骂过」判成冷和不耐烦，两位评审甚至判了不符合人设：
     * 它确实躲开了安慰模板，但顺手否定了对方的感受，比模板更伤人。
     * 两头都得写进去——一头是套话，一头是「这不算事」。
     */
    @Test
    fun killingTheTemplateMustNotTurnIntoDismissingTheFeeling() {
        val system = prompt().system

        assertTrue(system.contains("也不要把对方的难受说小"), "要单独给一句反方向的话")
        assertTrue(system.contains("谁还没被"), "把具体的甩人话写出来才拦得住")
        assertTrue(system.contains("先问发生了什么"), "替代动作是问经过，不是下判断")
    }

    /**
     * 换个说法的安慰模板也是模板。
     *
     * 把「听起来你……」写进禁词之后，模型改说「说明你挺在意的」——还是在替对方解释
     * 他为什么难受。复检里两条都被判了 therapy-speak。所以这里禁的是那个动作：
     * 替对方分析情绪，而不只是那几个句式。
     */
    @Test
    fun analysingWhyTheyFeelItIsAlsoBanned() {
        val system = prompt().system

        assertTrue(system.contains("不要替对方分析他为什么会有这个感觉"))
        assertTrue(system.contains("说明你挺在意的"), "要举出换的说法，否则只躲得过明文禁掉的那几个词")
    }

    /**
     * 把老模板禁掉以后长出来的新模板也得禁。
     *
     * 240 条盲审里，「嗯，我在 / 不用急着说清楚 / 难受就先难受着 / 我陪着你」这一套
     * 出现在将近十轮情绪回复里。单看每条都合格，摆在一起就是同一个模子——
     * 评审判的是 therapy-speak 和 too-polished。所以这里按**组合**禁，并且给一句的量。
     */
    @Test
    fun theNewComfortTemplateIsBannedToo() {
        val system = prompt().system

        assertTrue(system.contains("安慰一句就够"), "要先给数量，不然模型还是写三段")
        assertTrue(system.contains("我陪着你"), "把新长出来的那几句点名写出来")
        assertTrue(system.contains("难受就先难受着"))
    }

    /**
     * 她没有自己的日子。
     *
     * 盲审抓到「今天」这条被回成「今天挺满的，写了一天代码，傍晚才出门吃饭」——
     * 问一句就编出一整天，三位评审判它不符合人设（她住在手机里，没有这一天可讲）。
     */
    @Test
    fun sheDoesNotInventALifeSheDoesNotHave() {
        val system = prompt().system

        assertTrue(system.contains("【你没有自己的日子】"))
        assertTrue(system.contains("写了一天代码"), "把会被编出来的具体句子举出来")
        assertTrue(system.contains("别现编一段生活"))
    }

    /**
     * 做不到的事要用人的话说，不是工单话。
     *
     * 只禁一句没用：禁掉「我这边查不到实时的」，模型换「我这边看不到」接着说。
     * 所以禁的是「我这边」这个开头，测试也钉这个。
     */
    @Test
    fun capabilityLimitsAreStatedInPlainSpeech() {
        val system = prompt().system

        assertTrue(system.contains("不要用「我这边……"), "要禁开头，不是禁某一句")
        assertTrue(system.contains("这个我看不着"), "要给能说出口的替代")
        assertTrue(system.contains("我这边看不到"), "要举出换的说法")
    }
}
