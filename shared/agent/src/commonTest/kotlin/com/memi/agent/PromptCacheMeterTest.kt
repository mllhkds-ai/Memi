package com.memi.agent

import com.memi.agent.generation.PromptCacheMeter
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 前缀复用度量的行为约定：它衡量的是「从第一个字节开始重合了多少」，
 * 对应服务端上下文缓存能覆盖的范围。
 */
class PromptCacheMeterTest {

    @Test
    fun firstRequestHasNothingToReuse() = runTest {
        val meter = PromptCacheMeter()

        val report = meter.record("s1", prompt("system", "a"))

        assertEquals(0, report.reusedChars)
        assertEquals(0f, report.reuseRatio)
    }

    @Test
    fun appendedTurnReusesTheWholePrefix() = runTest {
        val meter = PromptCacheMeter()
        val system = "稳定的人格设定与说话风格。".repeat(50)
        meter.record("s1", prompt(system, "a"))

        val report = meter.record("s1", prompt(system, "a", "b", "c"))

        // system 和第一条 user 完全一致，上下文注入只发生在最后一条之前。
        assertEquals(2, report.reusedMessages)
        assertTrue(report.reuseRatio > 0.9f)
    }

    @Test
    fun changedSystemResetsReuse() = runTest {
        val meter = PromptCacheMeter()
        meter.record("s1", prompt("甲".repeat(400), "a"))

        val report = meter.record("s1", prompt("乙".repeat(400), "a"))

        assertTrue(report.reuseRatio < 0.1f)
    }

    @Test
    fun sessionsDoNotSharePrefixState() = runTest {
        val meter = PromptCacheMeter()
        meter.record("s1", prompt("system", "a"))

        val report = meter.record("s2", prompt("system", "a"))

        assertEquals(0f, report.reuseRatio)
    }

    private fun prompt(system: String, vararg messages: String) = LlmPrompt(
        system = system,
        messages = messages.map { LlmMessage(role = "user", content = it) },
    )
}
