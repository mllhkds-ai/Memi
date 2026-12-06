package com.memi.agent

import com.memi.agent.embedding.HashingEmbeddingModel
import com.memi.agent.planning.CalendarWriteIntentParser
import com.memi.agent.skill.SkillRouter
import com.memi.domain.agent.AgentEvent
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarWriteHitlTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = Instant.parse("2026-10-30T02:00:00Z").toEpochMilliseconds()

    @Test
    fun parsesChineseEventDraft() {
        val draft = CalendarWriteIntentParser.parse("帮我约明天下午3点牙医", now, zone)!!
        assertEquals("牙医", draft.title)
        val start = Instant.fromEpochMilliseconds(draft.startMillis).toLocalDateTime(zone)
        assertEquals(31, start.day)
        assertEquals(15, start.hour)
        assertEquals(0, start.minute)

        // 「3点的牙医」里时间后面的「的」不该留在标题里。
        val withDe = CalendarWriteIntentParser.parse("帮我约明天下午3点的牙医", now, zone)!!
        assertEquals("牙医", withDe.title)
    }

    @Test
    fun parsesHalfHourWeekdayAndEnglish() {
        val half = CalendarWriteIntentParser.parse("明天下午3点半帮我安排个复诊", now, zone)!!
        assertEquals("复诊", half.title)
        val halfStart = Instant.fromEpochMilliseconds(half.startMillis).toLocalDateTime(zone)
        assertEquals(15, halfStart.hour)
        assertEquals(30, halfStart.minute)

        val nextMonday = CalendarWriteIntentParser.parse("下周一上午10点创建日程：项目会", now, zone)!!
        assertEquals("项目会", nextMonday.title)
        val mondayStart = Instant.fromEpochMilliseconds(nextMonday.startMillis).toLocalDateTime(zone)
        assertEquals(2, mondayStart.day)
        assertEquals(10, mondayStart.hour)

        val english = CalendarWriteIntentParser.parse("schedule a meeting tomorrow at 3pm", now, zone)!!
        assertEquals("meeting", english.title)
        assertEquals(15, Instant.fromEpochMilliseconds(english.startMillis).toLocalDateTime(zone).hour)
    }

    @Test
    fun incompleteOrQueryRequestsAreNotDrafts() {
        assertNull(CalendarWriteIntentParser.parse("帮我约牙医", now, zone))
        assertNull(CalendarWriteIntentParser.parse("明天下午3点开会", now, zone))
        assertNull(CalendarWriteIntentParser.parse("明天有什么安排", now, zone))
    }

    @Test
    fun facadeRequestsConfirmationBeforeWriting() = runTest {
        val fixture = fixture()
        val session = fixture.conversations.createSession("新的对话", now)

        val events = fixture.facade.respond(session.id, "帮我约明天下午3点牙医").toList()
        val confirmation = events.filterIsInstance<AgentEvent.ConfirmationRequired>().single()
        val draft = confirmation.draft

        assertEquals("牙医", draft.title)
        assertEquals(0, fixture.executor.createCalls)
        assertTrue(
            events.filterIsInstance<AgentEvent.SkillActivated>()
                .any { it.skillId == "calendar_write" },
        )
        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertTrue(completed.message.content.contains("确认后我就写入"))
        assertTrue(fixture.audit.recorded.any { it.type == AgentAuditType.ACTION_REQUESTED })

        // 待确认卡先落库，卡片本身就是可回溯的凭据。
        assertNotNull(confirmation.cardMessageId)
        val card = fixture.conversations.messages.first { it.id == confirmation.cardMessageId }
        assertEquals(ActionCardState.PENDING, MessageProjection.actionCard(card)?.state)

        val outcome = fixture.facade.confirmCalendarEvent(session.id, draft)
        assertTrue(outcome.success)
        assertEquals(1, fixture.executor.createCalls)
        assertEquals("牙医", fixture.executor.lastCreatedDraft?.title)
        // 回执由卡片承载，不再追加一条文字消息。
        assertEquals(confirmation.cardMessageId, fixture.conversations.messages.last().id)
        assertTrue(
            fixture.audit.recorded.any {
                it.type == AgentAuditType.ACTION_CONFIRMED && it.success
            },
        )
    }

    @Test
    fun cancelDoesNotTouchCalendar() = runTest {
        val fixture = fixture()
        val session = fixture.conversations.createSession("新的对话", now)
        val events = fixture.facade.respond(session.id, "帮我约明天下午3点牙医").toList()
        val confirmation = events.filterIsInstance<AgentEvent.ConfirmationRequired>().single()

        fixture.facade.cancelCalendarEvent(session.id, confirmation.draft)

        assertEquals(0, fixture.executor.createCalls)
        // 取消不碰系统日历，也不追加文字；卡片状态由 UI 层回写成「已取消」。
        assertEquals(confirmation.cardMessageId, fixture.conversations.messages.last().id)
        assertTrue(fixture.audit.recorded.any { it.type == AgentAuditType.ACTION_CANCELLED })
    }

    @Test
    fun missingDetailsAsksForClarification() = runTest {
        val fixture = fixture()
        val session = fixture.conversations.createSession("新的对话", now)

        val events = fixture.facade.respond(session.id, "帮我约牙医").toList()

        assertTrue(events.filterIsInstance<AgentEvent.ConfirmationRequired>().isEmpty())
        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        // 原来回的是「我可以帮你写日历，但还需要明确的时间和事项」——工单口吻，盲审判像客服。
        assertTrue(completed.message.content.contains("明天下午三点"), completed.message.content)
        assertEquals(0, fixture.executor.createCalls)
    }

    private fun fixture(): Fixture {
        val time = FakeTime(now)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val personas = FakePersonaRepository()
        val executor = FakeToolExecutor()
        val audit = FakeAgentAuditRepository()
        val embedding = HashingEmbeddingModel()
        val model = FakeLanguageModel(configured = true)
        val extractor = com.memi.agent.memory.MemoryCandidateExtractor()
        val writer = com.memi.agent.memory.MemoryWriter(memories, time)
        val promptBuilder = com.memi.agent.generation.PromptBuilder()
        val facade = com.memi.agent.core.DefaultAgentFacade(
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
            toolExecutor = executor,
            skillRouter = SkillRouter(embedding),
            auditRepository = audit,
        )
        return Fixture(conversations, executor, audit, facade)
    }

    private data class Fixture(
        val conversations: FakeConversationRepository,
        val executor: FakeToolExecutor,
        val audit: FakeAgentAuditRepository,
        val facade: com.memi.agent.core.DefaultAgentFacade,
    )
}
