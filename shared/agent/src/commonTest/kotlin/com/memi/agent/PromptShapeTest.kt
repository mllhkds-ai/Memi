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
}
