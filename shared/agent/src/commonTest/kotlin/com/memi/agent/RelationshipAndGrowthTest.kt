package com.memi.agent

import com.memi.agent.core.RelationshipDynamics
import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.persona.PersonaGrowthEngine
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaGrowth
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 关系与人格的慢变量：涨得慢、会回落、一次不会走太远。
 *
 * 这些用例把「慢慢演变」拆成可数的性质来守：日上限、缺席衰减、
 * 冲突扣分、阶段门槛、冷却期、单次步长。
 */
class RelationshipAndGrowthTest {

    private val day = 24L * 60 * 60 * 1000

    private fun dynamics(time: FakeTime) = RelationshipDynamics(time, TimeZone.UTC)

    private fun perception(
        emotion: Emotion = Emotion.NEUTRAL,
        intent: Intent = Intent.SMALL_TALK,
        intensity: Float = 0.4f,
        risk: SafetyRisk = SafetyRisk.NONE,
    ) = PerceptionResult(
        intent = intent,
        emotion = emotion,
        emotionIntensity = intensity,
        keywords = emptySet(),
        risk = risk,
        rawText = "",
    )

    @Test
    fun oneDayOfChattingCannotFloodIntimacy() = runTest {
        val time = FakeTime()
        val engine = dynamics(time)
        var state = DynamicState()
        repeat(20) {
            state = engine.next(state, perception(intent = Intent.SHARE_FEELING), "今天有点累，想跟你说说话")
            time.advance(60_000)
        }
        assertTrue(state.intimacy <= 4, "一天里涨的亲密度必须有上限，实际 ${state.intimacy}")
        assertTrue(state.intimacy >= 2, "聊这么多总该往前走一点")
        assertEquals(20, state.totalTurns)
        assertEquals(20, state.deepTalks)
    }

    @Test
    fun absenceMakesTheHeartGrowFonderAndAlsoASteadyBitColder() = runTest {
        val time = FakeTime()
        val engine = dynamics(time)
        val threeDaysAgo = time.nowMillis() - 3 * day
        val state = DynamicState(
            intimacy = 40,
            lastInteractionAt = threeDaysAgo,
            firstInteractionAt = threeDaysAgo - 10 * day,
            dailyGainEpochDay = 0,
        )
        val next = engine.next(state, perception(), "我回来了")
        assertTrue(next.intimacy < 40, "几天没说话，应当有点生分，而不是原地不动")
        assertTrue(next.intimacy >= 36, "但也不该一下子掉太多")
    }

    @Test
    fun conflictCostsOnceAndShowsInMood() = runTest {
        val time = FakeTime()
        val engine = dynamics(time)
        var state = DynamicState(intimacy = 40, updatedAt = time.nowMillis())
        state = engine.next(state, perception(emotion = Emotion.ANGER, intensity = 0.8f), "烦死了别问了")
        assertEquals(Mood.SULKY, state.mood)
        assertTrue(state.intimacy < 40)
        assertEquals(1, state.conflicts)
    }

    @Test
    fun moodIsABaselineNotAReaction() = runTest {
        val time = FakeTime()
        val engine = dynamics(time)
        val excited = DynamicState(mood = Mood.HAPPY, moodIntensity = 0.8f)
        val next = engine.next(excited, perception(), "嗯")
        assertEquals(Mood.HAPPY, next.mood, "一句平淡的话不该把她的状态整体翻过去")
        assertTrue(next.moodIntensity < 0.8f, "但强度应当慢慢回落")
    }

    @Test
    fun growthStageNeedsMoreThanALongNight() {
        assertEquals(
            GrowthStage.SEEDLING,
            RelationshipDynamics.stageFor(intimacy = 85, totalTurns = 30, daysTogether = 1),
        )
        assertEquals(
            GrowthStage.COMPANION,
            RelationshipDynamics.stageFor(intimacy = 85, totalTurns = 30, daysTogether = 3),
        )
        assertEquals(
            GrowthStage.SOULMATE,
            RelationshipDynamics.stageFor(intimacy = 85, totalTurns = 400, daysTogether = 40),
        )
    }

    @Test
    fun stageNeverGoesBackwards() {
        val kept = RelationshipDynamics.nextStage(GrowthStage.BONDED, intimacy = 10, totalTurns = 5, daysTogether = 2)
        assertEquals(GrowthStage.BONDED, kept, "一起走到过哪一步，不该因为几天冷淡就被抹掉")
    }

    @Test
    fun growthWaitsForEnoughDaysAndEvidence() = runTest {
        val personas = FakePersonaRepository()
        val engine = PersonaGrowthEngine(personas)
        val time = FakeTime()

        val tooEarly = engine.evaluate(DynamicState(totalTurns = 5), memoryCount = 1, now = time.nowMillis(), daysTogether = 1)
        assertNull(tooEarly, "才聊几句就变，不叫慢慢长")

        val enough = DynamicState(totalTurns = 40, deepTalks = 10, lastInteractionAt = time.nowMillis())
        val promoted = assertNotNull(
            engine.evaluate(enough, memoryCount = 8, now = time.nowMillis(), daysTogether = 12),
        )
        assertTrue(promoted.promoted)
        assertTrue(promoted.growth.warmth > PersonaGrowth.NEUTRAL, "走心的对话多了，她该更会心疼人一点")
        assertTrue(
            promoted.growth.warmth - PersonaGrowth.NEUTRAL <= PersonaGrowth.PROMOTION_STEP + 0.0001f,
            "一次只挪一格，避免一次热聊把人设推走",
        )
        assertEquals(1, personas.growthReasonLog.size, "每一次长大都要留一句人话的理由")
    }

    @Test
    fun growthRespectsCooldown() = runTest {
        val personas = FakePersonaRepository()
        val time = FakeTime()
        personas.growth = PersonaGrowth(
            version = 2,
            warmth = 0.56f,
            lastPromotedAt = time.nowMillis() - day,
            updatedAt = time.nowMillis() - day,
        )
        val engine = PersonaGrowthEngine(personas)
        val state = DynamicState(totalTurns = 20, deepTalks = 8)

        assertNull(
            engine.evaluate(state, memoryCount = 20, now = time.nowMillis(), daysTogether = 1),
            "两次长大之间必须冷却，不能连着一路往上走",
        )
    }

    @Test
    fun growthStopsAtTheCeiling() = runTest {
        val personas = FakePersonaRepository()
        val time = FakeTime()
        personas.growth = PersonaGrowth(version = 9, warmth = PersonaGrowth.MAX_DIAL)
        val engine = PersonaGrowthEngine(personas)
        val state = DynamicState(totalTurns = 20, deepTalks = 8)

        assertNull(
            engine.evaluate(state, memoryCount = 4, now = time.nowMillis(), daysTogether = 1),
            "到上限就不该再产生新版本",
        )
    }

    @Test
    fun milestoneIsRecordedWithoutChangingHer() = runTest {
        val personas = FakePersonaRepository()
        val engine = PersonaGrowthEngine(personas)
        val time = FakeTime()
        val state = DynamicState(totalTurns = 50, deepTalks = 0, laughTurns = 0)

        val outcome = assertNotNull(
            engine.evaluate(state, memoryCount = 0, now = time.nowMillis(), daysTogether = 30),
        )
        assertTrue(!outcome.promoted, "只是到日子了，人格刻度不该动")
        assertTrue(outcome.growth.moments.any { it.id == "day:30" })
    }

    @Test
    fun riskyMessageAlwaysSurfacesConcern() = runTest {
        val time = FakeTime()
        val engine = dynamics(time)
        val next = engine.next(
            DynamicState(mood = Mood.HAPPY, moodIntensity = 0.9f),
            perception(emotion = Emotion.SADNESS, risk = SafetyRisk.SELF_HARM, intensity = 0.95f),
            "我不想活了",
        )
        assertEquals(Mood.CONCERNED, next.mood, "安全风险必须压过基线心情")
    }
}
