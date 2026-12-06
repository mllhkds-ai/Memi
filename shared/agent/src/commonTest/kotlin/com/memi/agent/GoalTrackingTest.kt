package com.memi.agent

import com.memi.agent.goal.GoalDueParser
import com.memi.agent.goal.GoalExtractionParser
import com.memi.agent.goal.GoalMiner
import com.memi.agent.proactive.ProactiveEngine
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalSource
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.ProactiveLevel
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoalTrackingTest {

    private val utc = TimeZone.UTC
    private val fridayMillis = LocalDate(2026, 11, 20).atTime(9, 0).toInstant(utc).toEpochMilliseconds()

    private fun parser(hourOffsetDays: Int = 0): GoalDueParser {
        val time = FakeTime(fridayMillis + hourOffsetDays * 86_400_000L)
        return GoalDueParser(time)
    }

    @Test
    fun due_parser_relative_and_weekday() {
        val p = parser()
        val saturday20 = LocalDate(2026, 11, 21).atTime(20, 0).toInstant(utc).toEpochMilliseconds()
        val wednesday20 = LocalDate(2026, 11, 25).atTime(20, 0).toInstant(utc).toEpochMilliseconds()
        val nextFriday20 = LocalDate(2026, 11, 27).atTime(20, 0).toInstant(utc).toEpochMilliseconds()

        assertEquals(saturday20, p.parse("周末", utc))
        assertEquals(wednesday20, p.parse("下周三", utc))
        assertEquals(nextFriday20, p.parse("下周五", utc))
        assertEquals(LocalDate(2026, 11, 22).atTime(20, 0).toInstant(utc).toEpochMilliseconds(), p.parse("后天", utc))
    }

    @Test
    fun due_parser_explicit_date_and_clock() {
        val p = parser()
        val expected = LocalDate(2026, 12, 3).atTime(15, 30).toInstant(utc).toEpochMilliseconds()
        assertEquals(expected, p.parse("12月3日下午3点半", utc))
        assertNull(p.parse("找个时间再说", utc))
    }

    @Test
    fun extraction_parser_reads_goals() {
        val raw = """{"items":[{"title":"给妈妈打电话","source":"promise","dueHint":"周末","note":""},{"title":"整理房间","source":"self","dueHint":"","note":""}]}"""
        val goals = GoalExtractionParser.parse(raw)
        assertEquals(2, goals.size)
        assertEquals(GoalSource.PROMISE, goals[0].source)
        assertEquals("周末", goals[0].dueHint)
        assertEquals(GoalSource.SELF, goals[1].source)
    }

    @Test
    fun miner_creates_and_dedupes() = runTest {
        val repo = FakeGoalRepository()
        val time = FakeTime(fridayMillis)
        val llm = FakeLanguageModel(configured = true).apply {
            summary = """{"items":[{"title":"给妈妈打电话","source":"promise","dueHint":"周末"}]}"""
        }
        val miner = GoalMiner(llm, repo, GoalDueParser(time), time)

        val first = miner.mine("我答应周末给妈妈打电话", "s1")
        assertEquals(1, first.created)
        val goal = repo.open().first()
        assertEquals("给妈妈打电话", goal.title)
        assertNotNull(goal.dueAt)

        llm.summary = """{"items":[{"title":"给妈妈打电话","source":"promise","dueHint":"周末"}]}"""
        val second = miner.mine("说过周末要给妈妈打电话", "s2")
        assertEquals(0, second.created)
        assertEquals(1, second.skippedDuplicate)
        assertEquals(1, repo.open().size)
    }

    @Test
    fun scan_goals_due_and_overdue_with_dedupe_and_level() = runTest {
        val goalRepo = FakeGoalRepository()
        val proactiveRepo = FakeProactiveRepository()
        val time = FakeTime(fridayMillis)
        val now = time.nowMillis()

        goalRepo.insert(Goal("g1", "临近的事", dueAt = now + 20 * 60_000L, createdAt = now))
        goalRepo.insert(Goal("g2", "逾期的事", dueAt = now - 2 * 3_600_000L, createdAt = now))
        goalRepo.insert(Goal("g3", "太远的事", dueAt = now + 10 * 3_600_000L, createdAt = now))

        val engine = ProactiveEngine(null, proactiveRepo, time, goalRepository = goalRepo)
        val first = engine.scanGoals()
        assertEquals(2, first.created)
        val second = engine.scanGoals()
        assertEquals(0, second.created)
        assertEquals(2, second.skipped)

        val suggestions = proactiveRepo.items
        assertEquals(2, suggestions.size)
        assertTrue(suggestions.all { it.kind == ProactiveKind.PROMISE_DUE })
        assertTrue(suggestions.all { it.level == ProactiveLevel.REMIND })
        assertTrue(suggestions.any { it.relatedId == "g1" })
        assertTrue(suggestions.any { it.relatedId == "g2" })
    }

    @Test
    fun completed_goal_is_not_scanned() = runTest {
        val goalRepo = FakeGoalRepository()
        val proactiveRepo = FakeProactiveRepository()
        val time = FakeTime(fridayMillis)
        val now = time.nowMillis()
        goalRepo.insert(Goal("g4", "做完的事", status = GoalStatus.DONE, dueAt = now - 60_000L, createdAt = now))

        val engine = ProactiveEngine(null, proactiveRepo, time, goalRepository = goalRepo)
        assertEquals(0, engine.scanGoals().created)
    }
}
