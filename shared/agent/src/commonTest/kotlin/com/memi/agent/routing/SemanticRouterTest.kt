package com.memi.agent.routing

import com.memi.agent.FakeLanguageModel
import com.memi.agent.perception.Intent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SemanticRouterTest {

    @Test
    fun returnsNullWhenModelIsNotConfigured() = runTest {
        val model = FakeLanguageModel(configured = false)
        val router = SemanticRouter(model)

        assertNull(router.route("过一会儿叫我喝水", emptyList(), NOW))
        assertEquals(0, model.completeCalls)
    }

    @Test
    fun parsesTimerToolFromJson() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """
                {"intent":"TASK_REQUEST","skills":["daily_review"],
                 "tool":{"name":"timer","time_expr":"过一会儿","label":"喝水"},"confidence":0.9}
            """.trimIndent(),
        )
        val decision = SemanticRouter(model).route("过一会儿叫我喝点水", emptyList(), NOW)

        assertEquals(Intent.TASK_REQUEST, decision?.intent)
        assertEquals(RoutedTool.TIMER, decision?.tool)
        assertEquals("过一会儿", decision?.timer?.timeExpr)
        assertEquals("喝水", decision?.timer?.label)
        assertEquals(listOf("daily_review"), decision?.skillIds)
    }

    @Test
    fun toleratesFencedJson() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """
                ```json
                {"intent":"QUESTION","skills":[],"tool":null,"confidence":0.7}
                ```
            """.trimIndent(),
        )

        assertNull(SemanticRouter(model).route("最近怎么样", emptyList(), NOW)?.tool)
    }

    @Test
    fun ignoresMalformedJson() = runTest {
        val model = FakeLanguageModel(configured = true, completionOverride = "我不太确定")
        assertNull(SemanticRouter(model).route("随便聊聊", emptyList(), NOW))
    }

    @Test
    fun ignoresLowConfidence() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """{"intent":"TASK_REQUEST","skills":[],"tool":{"name":"timer","time_expr":"10分钟后"},"confidence":0.3}""",
        )
        assertNull(SemanticRouter(model).route("提醒我一下", emptyList(), NOW))
    }

    @Test
    fun neverRoutesCalendarWrite() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """{"intent":"TASK_REQUEST","skills":["calendar_write"],"tool":{"name":"calendar.write"},"confidence":0.95}""",
        )
        val decision = SemanticRouter(model).route("帮我约明天的牙医", emptyList(), NOW)

        assertNull(decision?.tool)
        // 写日历的技能也不该由分类器加入，避免绕过确认流程。
        assertEquals(emptyList(), decision?.skillIds)
    }

    @Test
    fun dropsTimerWithoutTimeExprButKeepsIntent() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """{"intent":"TASK_REQUEST","skills":[],"tool":{"name":"timer","label":"喝水"},"confidence":0.8}""",
        )
        val decision = SemanticRouter(model).route("提醒我一下", emptyList(), NOW)

        assertNull(decision?.tool)
        assertEquals(Intent.TASK_REQUEST, decision?.intent)
    }

    @Test
    fun dropsDisabledSkill() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """{"intent":"TASK_REQUEST","skills":["daily_review"],"tool":null,"confidence":0.8}""",
        )
        val decision = SemanticRouter(model).route(
            text = "帮我整理一下",
            recent = emptyList(),
            nowMillis = NOW,
            enabledSkillIds = setOf("calendar_assistant"),
        )

        assertTrue(decision?.skillIds.isNullOrEmpty())
    }

    @Test
    fun timesOutToNull() = runTest {
        val model = FakeLanguageModel(
            configured = true,
            completionOverride = """{"intent":"TASK_REQUEST","skills":[],"tool":{"name":"timer","time_expr":"10分钟后"},"confidence":0.9}""",
            completeDelayMillis = 5_000,
        )
        val router = SemanticRouter(model, timeoutMillis = 800)

        assertNull(router.route("提醒我喝水", emptyList(), NOW))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
