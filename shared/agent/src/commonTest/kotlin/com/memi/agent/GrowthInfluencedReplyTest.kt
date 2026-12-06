package com.memi.agent

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.planning.ReplyLength
import com.memi.agent.planning.ReplyStrategy
import com.memi.domain.model.DynamicState
import com.memi.domain.model.PersonaGrowth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 人格要真的影响她怎么回，而不只是提示词里多一句话。
 *
 * 这里守的是两条最小可见的变化：愿意多说的人会说长一点，放松的人更容易顺手贴一张。
 * 同时守住边界——问答、回忆、安全场景不能被性格改动。
 */
class GrowthInfluencedReplyTest {

    private val neutralVariance = { 0.5f }

    private fun planner(roll: Float = 0.99f) =
        PolicyPlanner(stickerRoll = { roll }, variance = neutralVariance)

    private fun perception(
        intent: Intent = Intent.SMALL_TALK,
        emotion: Emotion = Emotion.NEUTRAL,
        text: String = "今天上班路上看到一只猫",
        risk: SafetyRisk = SafetyRisk.NONE,
        intensity: Float = 0.4f,
    ) = PerceptionResult(
        intent = intent,
        emotion = emotion,
        emotionIntensity = intensity,
        keywords = emptySet(),
        risk = risk,
        rawText = text,
    )

    private fun growth(talkativeness: Float = 0.5f, playfulness: Float = 0.5f) =
        PersonaGrowth(talkativeness = talkativeness, playfulness = playfulness)

    @Test
    fun talkativeHerSaysOneNotchMore() {
        val quietState = DynamicState(intimacy = 10)
        val base = planner().plan(perception(), emptyList(), quietState).length
        val talkative = planner()
            .plan(perception(), emptyList(), quietState, growth(talkativeness = 0.60f))
            .length

        assertEquals(ReplyLength.BRIEF, base, "出厂设置下，闲聊就是常态档")
        assertEquals(base.longer(), talkative, "变话多以后应当只挪一档，不是直接变成小作文")
    }

    @Test
    fun quietHerSaysOneNotchLess() {
        val plan = planner()
            .plan(
                perception(),
                emptyList(),
                DynamicState(intimacy = 10),
                growth(talkativeness = 0.40f),
            )
        assertEquals(ReplyLength.TERSE, plan.length)
    }

    @Test
    fun lengthNeverFallsBelowTheShortestRule() {
        val plan = planner()
            .plan(
                perception(text = "嗯嗯"),
                emptyList(),
                DynamicState(intimacy = 10),
                growth(talkativeness = 0.30f),
            )
        assertEquals(ReplyLength.TERSE, plan.length)
        assertTrue(plan.length.minChars <= plan.length.maxChars)
    }

    @Test
    fun questionsAndSafetyIgnoreHerMood() {
        val answer = planner().plan(
            perception(intent = Intent.QUESTION, text = "明天几点开会来着"),
            emptyList(),
            DynamicState(intimacy = 10),
            growth(talkativeness = 0.40f),
        )
        assertEquals(ReplyStrategy.ANSWER, answer.strategy)
        assertEquals(ReplyLength.BRIEF, answer.length, "答案要有地方放，不能被性格压短")

        val safety = planner().plan(
            perception(risk = SafetyRisk.SELF_HARM, emotion = Emotion.SADNESS, text = "我不想活了"),
            emptyList(),
            DynamicState(intimacy = 10),
            growth(talkativeness = 0.30f),
        )
        assertEquals(ReplyLength.EXPANDED, safety.length, "求助信息不能被压成一句口号")
    }

    @Test
    fun playfulnessShowsUpAsStickerChance() {
        // CELEBRATE 的基础概率 0.6，关系够近 ×1；抽到 0.55 时：
        // 出厂 ×1.0 会贴，偏内向 ×0.88 就不会。
        val state = DynamicState(intimacy = 50)
        val happy = perception(emotion = Emotion.JOY, text = "我升职啦")

        assertEquals(1, planner(roll = 0.55f).plan(happy, emptyList(), state).maxStickers)
        assertEquals(
            0,
            planner(roll = 0.55f).plan(happy, emptyList(), state, growth(playfulness = 0.30f)).maxStickers,
        )
        assertEquals(
            1,
            planner(roll = 0.65f).plan(happy, emptyList(), state, growth(playfulness = 0.72f)).maxStickers,
        )
    }

    @Test
    fun riskSituationNeverSendsAStickerEvenWhenPlayful() {
        val plan = planner(roll = 0f).plan(
            perception(risk = SafetyRisk.SELF_HARM, emotion = Emotion.SADNESS, text = "我不想活了"),
            emptyList(),
            DynamicState(intimacy = 90),
            growth(playfulness = 0.72f),
        )
        assertEquals(0, plan.maxStickers)
    }
}
