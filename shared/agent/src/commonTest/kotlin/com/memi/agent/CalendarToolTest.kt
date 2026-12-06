package com.memi.agent

import com.memi.agent.planning.CalendarIntentParser
import com.memi.domain.agent.AgentEvent
import com.memi.domain.agent.AgentPhase
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarToolTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = Instant.parse("2026-10-30T02:00:00Z").toEpochMilliseconds()

    @Test
    fun parsesTodayAndTomorrowRanges() {
        val today = CalendarIntentParser.parse("今天有什么安排？", now, zone)!!
        assertEquals("今天", today.label)
        assertEquals(2026, Instant.fromEpochMilliseconds(today.startMillis).toLocalDateTime(zone).date.year)
        assertEquals(30, Instant.fromEpochMilliseconds(today.startMillis).toLocalDateTime(zone).date.day)

        val tomorrow = CalendarIntentParser.parse("明天有会吗", now, zone)!!
        assertEquals("明天", tomorrow.label)
        assertEquals(31, Instant.fromEpochMilliseconds(tomorrow.startMillis).toLocalDateTime(zone).date.day)
    }

    @Test
    fun parsesWeekAndIgnoresCreateIntent() {
        val nextWeek = CalendarIntentParser.parse("下周有什么日程", now, zone)!!
        assertEquals("下周", nextWeek.label)
        // 2026-10-30 is Friday; next week starts Monday 2026-11-02.
        assertEquals(2, Instant.fromEpochMilliseconds(nextWeek.startMillis).toLocalDateTime(zone).date.day)

        assertNull(CalendarIntentParser.parse("帮我安排明天下午3点的牙医", now, zone))
        assertNull(CalendarIntentParser.parse("我跑了30分钟", now, zone))
    }

    @Test
    fun parsesEnglishCalendarQuery() {
        assertEquals("明天", CalendarIntentParser.parse("What's on my calendar tomorrow?", now, zone)?.label)
        assertEquals("今天", CalendarIntentParser.parse("show my agenda", now, zone)?.label)
    }

    @Test
    fun facadeQueriesCalendarAndReplies() = runTest {
        val time = FakeTime(now)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val personas = FakePersonaRepository()
        val executor = FakeToolExecutor()
        // 日历查询现在只由语义路由触发：规则层不再"看到安排 + 今天"就查日历。
        val model = FakeLanguageModel(configured = true).apply {
            completionOverride = CALENDAR_ROUTE
        }
        val session = conversations.createSession("新的对话", now)

        val events = calendarFacade(
            conversations = conversations,
            memories = memories,
            personas = personas,
            time = time,
            executor = executor,
            model = model,
        ).respond(session.id, "今天有什么安排？").toList()

        assertTrue(executor.lastCalendarRange != null)
        assertEquals("今天", executor.lastCalendarRange?.label)
        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertTrue(completed.message.content.isNotBlank())
        // 日程内容交给模型组织语言，确认它确实被塞进了上下文。
        assertTrue(model.prompts.last().allContent().contains("15:00 牙医"))
        assertTrue(events.filterIsInstance<AgentEvent.PhaseChanged>().any { it.phase == AgentPhase.TOOLING })
    }

    @Test
    fun facadeExplainsCalendarPermissionFailure() = runTest {
        val time = FakeTime(now)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val personas = FakePersonaRepository()
        val executor = FakeToolExecutor().apply {
            calendarResult = ToolExecution(false, "还没有日历权限", ToolKind.CALENDAR_QUERY)
        }
        val model = FakeLanguageModel(configured = true).apply {
            completionOverride = CALENDAR_ROUTE
        }
        val session = conversations.createSession("新的对话", now)

        val events = calendarFacade(
            conversations = conversations,
            memories = memories,
            personas = personas,
            time = time,
            executor = executor,
            model = model,
        ).respond(session.id, "明天有什么安排").toList()

        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertTrue(completed.message.content.isNotBlank())
        assertTrue(model.prompts.last().allContent().contains("查询失败"))
        assertTrue(model.prompts.last().allContent().contains("日历权限"))
    }

    private fun calendarFacade(
        conversations: FakeConversationRepository,
        memories: FakeMemoryRepository,
        personas: FakePersonaRepository,
        time: FakeTime,
        executor: FakeToolExecutor,
        model: FakeLanguageModel = FakeLanguageModel(configured = true),
    ): com.memi.agent.core.DefaultAgentFacade {
        val extractor = com.memi.agent.memory.MemoryCandidateExtractor()
        val writer = com.memi.agent.memory.MemoryWriter(memories, time)
        val promptBuilder = com.memi.agent.generation.PromptBuilder()
        return com.memi.agent.core.DefaultAgentFacade(
            conversationRepository = conversations,
            personaRepository = personas,
            languageModel = model,
            perceptionEngine = com.memi.agent.perception.RuleBasedPerceptionEngine(),
            memoryGateway = com.memi.agent.memory.MemoryGateway(memories, time),
            policyPlanner = com.memi.agent.planning.PolicyPlanner { NEUTRAL_VARIANCE },
            promptBuilder = promptBuilder,
            validator = com.memi.agent.validation.PersonaValidator(),
            extractor = extractor,
            memoryWriter = writer,
            consolidator = com.memi.agent.memory.SessionConsolidator(
                conversationRepository = conversations,
                memoryRepository = memories,
                languageModel = model,
                promptBuilder = promptBuilder,
                extractor = extractor,
                memoryWriter = writer,
                time = time,
            ),
            time = time,
            toolExecutor = executor,
            semanticRouter = com.memi.agent.routing.SemanticRouter(model),
        )
    }

    private companion object {
        /** 语义路由对「问日程」的典型输出。 */
        const val CALENDAR_ROUTE =
            """{"intent":"QUESTION","skills":["calendar_assistant"],"tool":{"name":"calendar.query"},"confidence":0.92}"""
    }
}
