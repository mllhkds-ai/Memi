package com.memi.agent

import com.memi.agent.insight.LifeAnalysisService
import com.memi.domain.health.HealthSnapshot
import com.memi.domain.health.HealthWorkout
import com.memi.domain.insight.AppUsage
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.model.DefaultPersona
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LifeAnalysisServiceTest {

    @Test
    fun `no model configured returns null`() = runTest {
        val service = LifeAnalysisService(FakeLanguageModel(configured = false))
        assertNull(service.analyze(usage(), digest = null, observations = emptyList()))
        assertTrue(!service.available)
    }

    @Test
    fun `configured model only gets aggregates`() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            summary = "今天在 B 站待得有点久，晚上早点休息。",
        )
        val text = LifeAnalysisService(model).analyze(
            usage = usage(),
            digest = null,
            observations = emptyList(),
        )

        assertEquals("今天在 B 站待得有点久，晚上早点休息。", text)
        val prompt = model.prompts.single()
        val facts = prompt.messages.single().content
        assertTrue(facts.contains("B 站"))
        assertTrue(facts.contains("5 小时"))
        assertTrue(facts.contains("3 天"))
        assertTrue(!facts.contains("通知正文"))
    }

    @Test
    fun `health data joins the analysis facts and prompt uses persona name`() = runTest {
        val model = FakeLanguageModel(configured = true, summary = "今天动得不错。")
        val persona = FakePersonaRepository().apply {
            core = DefaultPersona.create().copy(name = "阿团")
        }
        val health = HealthSnapshot(
            available = true,
            stepsToday = 8_000,
            stepsWeek = 40_000,
            sleepMinutesLastNight = 7 * 60 + 20,
            workoutMinutesWeek = 90,
            workouts = listOf(HealthWorkout("跑步", startAt = 1L, minutes = 30)),
            devices = listOf("HUAWEI WATCH GT 5"),
        )

        LifeAnalysisService(model, persona).analyze(
            usage = usage(),
            digest = null,
            observations = emptyList(),
            health = health,
        )

        val prompt = model.prompts.single()
        val facts = prompt.messages.single().content
        assertTrue(prompt.system.contains("你是阿团"), prompt.system)
        assertTrue(!prompt.system.contains("米米"))
        assertTrue(facts.contains("8000 步"), facts)
        assertTrue(facts.contains("本周累计 40000 步"), facts)
        assertTrue(facts.contains("昨晚睡了 7 小时 20 分钟"), facts)
        assertTrue(facts.contains("最近的运动：跑步 30 分钟"), facts)
        assertTrue(facts.contains("HUAWEI WATCH GT 5"), facts)
    }

    private fun usage() = UsageSnapshot(
        available = true,
        days = 7,
        todayMinutes = 300,
        topApps = listOf(AppUsage("tv.example", "B 站", 180)),
        lateNightDays = 3,
    )
}
