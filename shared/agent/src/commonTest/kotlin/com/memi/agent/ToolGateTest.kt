package com.memi.agent

import com.memi.agent.core.DefaultAgentFacade
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.routing.RoutedTool
import com.memi.agent.routing.RoutedToolPolicy
import com.memi.agent.routing.SemanticRouter
import com.memi.agent.skill.DailyReviewService
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.agent.AgentEvent
import com.memi.domain.model.MessageRole
import com.memi.domain.repository.SkillSettingsRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P0 收口：工具只在「归属技能开着」且「模型明确要」的时候才执行。
 *
 * 三件事必须同时成立，缺一就会答非所问：
 * 1. 规则层不再凭关键词直接跑日历/日报；
 * 2. 关掉的技能把对应工具从分类器菜单里拿掉；
 * 3. 执行前再查一次开关，防止模型自己编一个工具名。
 */
class ToolGateTest {

    private val neutralPlanner = PolicyPlanner { NEUTRAL_VARIANCE }

    private fun facade(
        time: FakeTime,
        model: FakeLanguageModel,
        executor: FakeToolExecutor,
        conversations: FakeConversationRepository,
        audit: FakeAgentAuditRepository = FakeAgentAuditRepository(),
        semanticRouter: SemanticRouter? = null,
        skillSettings: SkillSettingsRepository? = null,
    ): DefaultAgentFacade {
        val memories = FakeMemoryRepository()
        val extractor = MemoryCandidateExtractor()
        val writer = MemoryWriter(memories, time)
        val promptBuilder = PromptBuilder()
        val personas = FakePersonaRepository()
        return DefaultAgentFacade(
            conversationRepository = conversations,
            personaRepository = personas,
            languageModel = model,
            perceptionEngine = RuleBasedPerceptionEngine(),
            memoryGateway = MemoryGateway(memories, time),
            policyPlanner = neutralPlanner,
            promptBuilder = promptBuilder,
            validator = PersonaValidator(),
            extractor = extractor,
            memoryWriter = writer,
            consolidator = SessionConsolidator(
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
            skillSettingsRepository = skillSettings,
            auditRepository = audit,
            semanticRouter = semanticRouter,
            dailyReviewService = DailyReviewService(conversations, memories, time),
        )
    }

    @Test
    fun casualChatWithCalendarWordsNoLongerQueriesCalendar() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())

        // 「安排」「今天」都在日历词典里，但这是一句倾诉，不是问日程。
        facade(time, model, executor, conversations)
            .respond(session.id, "今天安排得一团糟，什么事都没推进")
            .toList()

        assertNull(executor.lastCalendarRange, "闲聊不该触发日历查询")
        assertTrue(model.prompts.last().allContent().contains("一团糟"))
    }

    @Test
    fun casualChatWithReviewKeywordNoLongerRunsDailyReview() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val audit = FakeAgentAuditRepository()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())

        val events = facade(time, model, executor, conversations, audit)
            .respond(session.id, "回顾一下我小时候，那时候特别怕黑")
            .toList()

        assertTrue(
            audit.recorded.none { it.toolId == "review.today" },
            "带「回顾」的闲聊不该直接跑日报",
        )
        assertTrue(events.any { it is AgentEvent.BubbleCommitted })
        assertTrue(!model.prompts.last().allContent().contains("【今天可以回顾的素材】"))
    }

    @Test
    fun disablingCalendarSkillTakesTheToolOffTheMenu() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true).apply {
            // 模型仍然"想"查日历：即便这样，菜单里没有就不该执行。
            completionOverride =
                """{"intent":"QUESTION","skills":["calendar_assistant"],"tool":{"name":"calendar.query"},"confidence":0.95}"""
        }
        val session = conversations.createSession("新的对话", time.nowMillis())

        facade(
            time = time,
            model = model,
            executor = executor,
            conversations = conversations,
            semanticRouter = SemanticRouter(model),
            skillSettings = FakeSkillSettingsRepository(
                setOf("daily_review", "memory_companion", "calendar_write"),
            ),
        ).respond(session.id, "明天有什么安排").toList()

        assertNull(executor.lastCalendarRange, "技能关掉以后日程查询不该再执行")
        // 仍然要正常回一句话，而不是把这一轮变成错误。
        assertTrue(conversations.messages.any { it.role == MessageRole.ASSISTANT })
    }

    @Test
    fun disablingReviewSkillStopsTheReviewTool() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val audit = FakeAgentAuditRepository()
        val model = FakeLanguageModel(configured = true).apply {
            completionOverride =
                """{"intent":"TASK_REQUEST","skills":["daily_review"],"tool":{"name":"review.today"},"confidence":0.95}"""
        }
        val session = conversations.createSession("新的对话", time.nowMillis())

        facade(
            time = time,
            model = model,
            executor = executor,
            conversations = conversations,
            audit = audit,
            semanticRouter = SemanticRouter(model),
            skillSettings = FakeSkillSettingsRepository(
                setOf("calendar_assistant", "memory_companion", "calendar_write"),
            ),
        ).respond(session.id, "帮我回顾一下今天").toList()

        assertTrue(audit.recorded.none { it.toolId == "review.today" })
    }

    @Test
    fun timerBelongsToNoSkillSoItIsAlwaysAllowed() {
        assertNull(RoutedToolPolicy.ownerSkillId(RoutedTool.TIMER), "倒计时不属于任何技能")
        assertTrue(RoutedToolPolicy.isEnabled(RoutedTool.TIMER, enabledSkillIds = emptySet()))
    }

    @Test
    fun toolOwnershipComesFromSkillManifests() {
        assertEquals("calendar_assistant", RoutedToolPolicy.ownerSkillId(RoutedTool.CALENDAR_QUERY))
        assertEquals("daily_review", RoutedToolPolicy.ownerSkillId(RoutedTool.DAILY_REVIEW))
        assertEquals(
            setOf(RoutedTool.TIMER),
            RoutedToolPolicy.allowedTools(setOf("memory_companion")),
            "只开记忆陪伴时，只剩不属于技能的工具",
        )
        assertEquals(
            RoutedTool.entries.toSet(),
            RoutedToolPolicy.allowedTools(null),
            "没有设置仓库时按默认（全开）处理",
        )
    }
}
