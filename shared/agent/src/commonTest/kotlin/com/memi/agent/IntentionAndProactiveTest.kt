package com.memi.agent

import com.memi.agent.intention.IntentionExtractionParser
import com.memi.agent.intention.IntentionMiner
import com.memi.agent.proactive.ProactiveEngine
import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.ProactiveLevel
import com.memi.domain.model.ProactiveStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IntentionAndProactiveTest {

    @Test
    fun parser_reads_preferences_and_contradictions() {
        val raw = """
            ```json
            {"items":[
              {"type":"preference","subject":"靠窗位","statement":"用户偏好靠窗的座位","contexts":["乘车"],"confidence":0.75,"contradicts":""},
              {"type":"routine","subject":"出差整理","statement":"用户出差前会整理资料","contexts":["出差"],"confidence":0.6,"contradicts":""},
              {"type":"preference","subject":"靠窗位","statement":"用户现在讨厌靠窗","confidence":0.7,"contradicts":"靠窗位"}
            ]}
            ```
        """.trimIndent()
        val result = IntentionExtractionParser.parse(raw)
        assertEquals(2, result.candidates.size)
        assertEquals(1, result.contradictions.size)
        assertEquals(IntentionKind.PREFERENCE, result.candidates.first().kind)
        assertEquals("靠窗位", result.contradictions.first().contradictsSubject)
    }

    @Test
    fun parser_returns_empty_on_garbage() {
        assertTrue(IntentionExtractionParser.parse("这不是 JSON").candidates.isEmpty())
    }

    @Test
    fun miner_creates_then_reinforces() = runTest {
        val repo = FakeIntentionRepository()
        val time = FakeTime()
        val llm = FakeLanguageModel(configured = true).apply {
            summary = """{"items":[{"type":"preference","subject":" sweet","statement":"用户喜欢少糖咖啡","contexts":["咖啡"],"confidence":0.7,"contradicts":""}]}"""
        }
        val miner = IntentionMiner(llm, repo, time)

        miner.mine("我平时爱喝少糖的咖啡", "s1")
        val first = repo.items.first()
        assertEquals(1, first.evidenceCount)

        miner.mine("还是少糖咖啡好喝", "s2")
        val updated = repo.items.first()
        assertEquals(2, updated.evidenceCount)
        assertTrue(updated.confidence > first.confidence)
    }

    @Test
    fun miner_marks_conflict_without_overwriting() = runTest {
        val repo = FakeIntentionRepository()
        val llm = FakeLanguageModel(configured = true).apply {
            summary = """{"items":[{"type":"preference","subject":"靠窗位","statement":"用户偏好靠窗","confidence":0.8,"contradicts":""}]}"""
        }
        val miner = IntentionMiner(llm, repo, FakeTime())
        miner.mine("坐车我总选靠窗", "s1")

        llm.summary = """{"items":[{"type":"preference","subject":"靠窗位","statement":"用户现在更爱过道","confidence":0.7,"contradicts":"靠窗位"}]}"""
        val outcome = miner.mine("现在坐车我喜欢过道了", "s2")

        assertEquals(1, outcome.contradicted)
        val old = repo.items.first { it.statement == "用户偏好靠窗" }
        val new = repo.items.first { it.statement == "用户现在更爱过道" }
        assertEquals(IntentionStatus.CONTRADICTED, old.status)
        assertEquals(old.id, new.supersededBy)
        assertTrue(new.confidence <= 0.5f)
    }

    @Test
    fun miner_filters_expired_intentions() = runTest {
        val repo = FakeIntentionRepository()
        val time = FakeTime()
        val llm = FakeLanguageModel(configured = false)
        val miner = IntentionMiner(llm, repo, time, staleWindowMillis = 1000L)
        val stale = com.memi.domain.model.IntentionProfile(
            id = "i1",
            kind = IntentionKind.PREFERENCE,
            subject = "旧偏好",
            statement = "用户喜欢旧东西",
            confidence = 0.9f,
            firstSeenAt = time.nowMillis(),
            lastSeenAt = time.nowMillis(),
            lastVerifiedAt = time.nowMillis(),
        )
        repo.upsert(stale)
        time.advance(2000L)
        assertTrue(miner.usableFor("东西", emptySet()).isEmpty())
        miner.mine("随便聊聊", null)
        assertEquals(IntentionStatus.STALE, repo.items.first().status)
    }

    @Test
    fun proactive_engine_dedupes_and_respects_level() = runTest {
        val executor = FakeToolExecutor()
        val repo = FakeProactiveRepository()
        val time = FakeTime()
        executor.upcoming = listOf(
            CalendarUpcoming("e1", "牙医", time.nowMillis() + 20 * 60_000L, minutesUntilStart = 20),
        )
        val engine = ProactiveEngine(executor, repo, time, lookaheadMinutes = 120, leadMinutes = 30)

        val first = engine.scanCalendar()
        assertEquals(1, first.created)
        val second = engine.scanCalendar()
        assertEquals(0, second.created)
        assertEquals(1, second.skipped)
        assertEquals(1, repo.items.size)
        assertEquals(ProactiveLevel.SUGGEST, repo.items.first().level)
        assertTrue(repo.items.first().level.ordinal <= repo.items.first().maxLevel.ordinal)
    }

    @Test
    fun proactive_engine_ignores_far_events() = runTest {
        val executor = FakeToolExecutor()
        val repo = FakeProactiveRepository()
        executor.upcoming = listOf(
            CalendarUpcoming("e2", "下月会议", 0L, minutesUntilStart = 90),
        )
        val engine = ProactiveEngine(executor, repo, FakeTime(), leadMinutes = 30)
        assertEquals(0, engine.scanCalendar().created)
        assertFalse(repo.items.isNotEmpty())
    }
}
