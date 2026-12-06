package com.memi.agent

import com.memi.agent.embedding.HashingEmbeddingModel
import com.memi.agent.skill.DailyReviewService
import com.memi.agent.skill.BuiltInSkills
import com.memi.agent.skill.SkillRouter
import com.memi.agent.skill.SkillSelection
import com.memi.domain.agent.AgentEvent
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkillLayerTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = Instant.parse("2026-10-30T02:00:00Z").toEpochMilliseconds()
    private val startOfDay = Instant.fromEpochMilliseconds(now)
        .toLocalDateTime(zone).date.atStartOfDayIn(zone).toEpochMilliseconds()

    @Test
    fun routesDailyReviewCalendarAndMemoryByRules() = runTest {
        val router = SkillRouter(HashingEmbeddingModel())

        assertEquals("daily_review", router.route("今天过得怎么样").first().manifest.id)
        assertEquals("calendar_assistant", router.route("明天有什么安排").first().manifest.id)
        assertEquals("memory_companion", router.route("你还记得我吗").first().manifest.id)
        assertTrue(router.route("我饿了").isEmpty())
    }

    @Test
    fun promptOnlyCarriesTopTwoSkills() {
        val persona = com.memi.domain.model.DefaultPersona.create()
        val state = com.memi.domain.model.DynamicState()
        val plan = com.memi.agent.planning.ReplyPlan(
            com.memi.agent.planning.ReplyStrategy.CASUAL,
            "",
            3,
            false,
        )
        val perception = com.memi.agent.perception.RuleBasedPerceptionEngine()
            .analyze("你好", emptyList())
        val prompt = com.memi.agent.generation.PromptBuilder().build(
            persona = persona,
            state = state,
            memories = emptyList(),
            working = emptyList(),
            plan = plan,
            perception = perception,
            skills = BuiltInSkills.all.mapIndexed { index, skill ->
                SkillSelection(skill, 1f - index * 0.1f, "test")
            },
        )
        assertTrue(prompt.allContent().contains("每日回顾"))
        assertTrue(prompt.allContent().contains("写入日历"))
        assertTrue(!prompt.allContent().contains("日程管家"))
        assertTrue(!prompt.allContent().contains("记忆陪伴"))
    }

    @Test
    fun disabledSkillIsNotRouted() = runTest {
        val routed = SkillRouter(HashingEmbeddingModel()).route(
            text = "今天过得怎么样",
            enabledSkillIds = setOf("calendar_assistant", "memory_companion"),
        )
        assertTrue(routed.none { it.manifest.id == "daily_review" })
    }

    @Test
    fun routerReturnsAtMostTwoSkills() = runTest {
        val routed = SkillRouter(HashingEmbeddingModel()).route("回顾一下今天，顺便看看明天的日程")
        assertEquals(2, routed.size)
        assertTrue(routed.any { it.manifest.id == "daily_review" })
        assertTrue(routed.any { it.manifest.id == "calendar_assistant" })
    }

    @Test
    fun dailyReviewAggregatesTodayData() = runTest {
        val time = FakeTime(now)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("今天", startOfDay)
        conversations.appendMessage(
            ChatMessage("u1", session.id, MessageRole.USER, "今天去看了牙医", startOfDay + 3_600_000),
        )
        conversations.appendMessage(
            ChatMessage("a1", session.id, MessageRole.ASSISTANT, "希望一切顺利", startOfDay + 3_660_000),
        )
        memories.insert(
            MemoryItem(
                id = "m1",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.EVENT,
                content = "用户今天去看了牙医",
                importance = 0.8f,
                createdAt = startOfDay + 3_600_000,
                lastAccessedAt = startOfDay + 3_600_000,
            ),
        )
        memories.insert(
            MemoryItem(
                id = "summary",
                layer = MemoryLayer.SHORT_TERM,
                category = MemoryCategory.SUMMARY,
                content = "今天的会话摘要",
                importance = 0.95f,
                createdAt = startOfDay + 3_700_000,
                lastAccessedAt = startOfDay + 3_700_000,
            ),
        )

        val review = DailyReviewService(conversations, memories, time, zone).build()

        assertTrue(review.contains("聊了 1 轮"))
        assertTrue(review.contains("牙医"))
        assertTrue(review.contains("记住了 1 件新小事"))
    }

    @Test
    fun facadeActivatesDailyReviewSkill() = runTest {
        val time = FakeTime(now)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val personas = FakePersonaRepository()
        val session = conversations.createSession("今天", startOfDay)
        conversations.appendMessage(
            ChatMessage("u0", session.id, MessageRole.USER, "今天有点累", startOfDay + 60_000),
        )
        memories.insert(
            MemoryItem(
                id = "m1",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.PREFERENCE,
                content = "用户喜欢不加糖的美式",
                importance = 0.7f,
                createdAt = startOfDay + 120_000,
                lastAccessedAt = startOfDay + 120_000,
            ),
        )

        val audit = FakeAgentAuditRepository()
        val model = FakeLanguageModel(configured = true).apply {
            // 日报现在由语义路由触发；规则命中只负责把技能说明放进提示词。
            completionOverride =
                """{"intent":"TASK_REQUEST","skills":["daily_review"],"tool":{"name":"review.today"},"confidence":0.9}"""
        }
        val facade = skillFacade(conversations, memories, personas, time, audit, model)
        val events = facade.respond(session.id, "今天过得怎么样？").toList()

        val activated = events.filterIsInstance<AgentEvent.SkillActivated>()
        assertTrue(activated.any { it.skillId == "daily_review" })
        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertTrue(completed.message.content.isNotBlank())
        // 回顾素材交给模型改写成口吻，确认素材本身进了上下文。
        assertTrue(model.prompts.last().allContent().contains("聊了 1 轮"))
        assertTrue(model.prompts.last().allContent().contains("美式"))
        assertTrue(audit.recorded.any {
            it.type == AgentAuditType.SKILL_ACTIVATED && it.skillId == "daily_review"
        })
        assertTrue(audit.recorded.any {
            it.type == AgentAuditType.TOOL_EXECUTED && it.toolId == "review.today" && it.success
        })
        assertTrue(audit.recorded.none { it.detail?.contains("美式") == true })
    }

    private fun skillFacade(
        conversations: FakeConversationRepository,
        memories: FakeMemoryRepository,
        personas: FakePersonaRepository,
        time: FakeTime,
        auditRepository: com.memi.domain.repository.AgentAuditRepository? = null,
        model: FakeLanguageModel = FakeLanguageModel(configured = true),
    ): com.memi.agent.core.DefaultAgentFacade {
        val embedding = HashingEmbeddingModel()
        val extractor = com.memi.agent.memory.MemoryCandidateExtractor()
        val writer = com.memi.agent.memory.MemoryWriter(memories, time)
        val promptBuilder = com.memi.agent.generation.PromptBuilder()
        return com.memi.agent.core.DefaultAgentFacade(
            conversationRepository = conversations,
            personaRepository = personas,
            languageModel = model,
            perceptionEngine = com.memi.agent.perception.RuleBasedPerceptionEngine(),
            memoryGateway = com.memi.agent.memory.MemoryGateway(memories, time, embedding, null),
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
            skillRouter = SkillRouter(embedding),
            dailyReviewService = DailyReviewService(conversations, memories, time, zone),
            auditRepository = auditRepository,
            semanticRouter = com.memi.agent.routing.SemanticRouter(model),
        )
    }
}
