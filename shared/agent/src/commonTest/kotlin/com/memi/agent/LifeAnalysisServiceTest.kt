package com.memi.agent

import com.memi.agent.insight.LifeAnalysisService
import com.memi.domain.insight.AppUsage
import com.memi.domain.insight.UsageSnapshot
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

    private fun usage() = UsageSnapshot(
        available = true,
        days = 7,
        todayMinutes = 300,
        topApps = listOf(AppUsage("tv.example", "B 站", 180)),
        lateNightDays = 3,
    )
}
