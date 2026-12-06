package com.memi.agent

import com.memi.agent.core.DefaultAgentFacade
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.reminder.ReminderDate
import com.memi.agent.reminder.ReminderPeriod
import com.memi.agent.reminder.ReminderResolution
import com.memi.agent.reminder.ReminderResolver
import com.memi.agent.reminder.ReminderSlotParser
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.agent.AgentEvent
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.MessageProjection
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimerToolTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    @Test
    fun parsesDurationAndLabel() {
        val draft = ReminderSlotParser.parseRequest("10分钟后提醒我喝水")
        assertEquals(10, draft?.durationMinutes)
        assertEquals("喝水", draft?.label)
    }

    @Test
    fun parsesChineseNumeralAndHalfHour() {
        assertEquals(30, ReminderSlotParser.parseRequest("帮我定个半小时计时器")?.durationMinutes)
        assertEquals(90, ReminderSlotParser.parseRequest("一个半小时后叫我")?.durationMinutes)
        assertEquals(90, ReminderSlotParser.parseRequest("1小时30分钟计时")?.durationMinutes)
    }

    @Test
    fun parsesEnglishTimer() {
        val draft = ReminderSlotParser.parseRequest("Remind me in 2 minutes to drink water")
        assertEquals(2, draft?.durationMinutes)
        assertEquals("drink water", draft?.label)
    }

    @Test
    fun ignoresDurationWithoutTimerIntent() {
        assertNull(ReminderSlotParser.parseRequest("我跑了30分钟"))
        assertNull(ReminderSlotParser.parseRequest("你看现在几点"))
        // 说的是过去，不能反过来问"几点"。
        assertNull(ReminderSlotParser.parseRequest("昨天早上7点提醒我"))
    }

    @Test
    fun questionsAboutTheFeatureDoNotBecomeReminders() {
        assertNull(ReminderSlotParser.parseRequest("计时器怎么用"))
        assertNull(ReminderSlotParser.parseRequest("倒计时还有多久"))
        assertNull(ReminderSlotParser.parseRequest("闹钟怎么关"))
        assertNull(ReminderSlotParser.parseRequest("你叫我干嘛"))
        // 明确在提请求、只是没说时间，才反问。
        assertNotNull(ReminderSlotParser.parseRequest("提醒我喝水"))
        assertNotNull(ReminderSlotParser.parseRequest("过一会儿叫我喝点水"))
    }

    /**
     * 解析只出槽位：没有时段的「一点」必须保持 period=null，
     * 不能像旧实现那样直接补成凌晨一点或明天一点。
     */
    @Test
    fun parsesClockSlotsWithoutGuessing() {
        val tomorrowMorning = ReminderSlotParser.parseRequest("明天早上7点叫我起床")
        assertEquals(ReminderDate.TOMORROW, tomorrowMorning?.date)
        assertEquals(ReminderPeriod.MORNING, tomorrowMorning?.period)
        assertEquals(7, tomorrowMorning?.hour)
        assertEquals("起床", tomorrowMorning?.label)

        val afternoon = ReminderSlotParser.parseRequest("下午三点提醒我开会")
        assertNull(afternoon?.date)
        assertEquals(ReminderPeriod.AFTERNOON, afternoon?.period)
        assertEquals(3, afternoon?.hour)

        val colon = ReminderSlotParser.parseRequest("8:30提醒我吃药")
        assertNull(colon?.date)
        assertNull(colon?.period)
        assertEquals(8, colon?.hour)
        assertEquals(30, colon?.minute)

        val tonight = ReminderSlotParser.parseRequest("今晚10点提醒我睡觉")
        assertEquals(ReminderDate.TODAY, tonight?.date)
        assertEquals(ReminderPeriod.EVENING, tonight?.period)
        assertEquals(10, tonight?.hour)

        // 「等下一点」里的「一点」是钟点，但分不清上午下午——保留歧义，不猜。
        val bare = ReminderSlotParser.parseRequest("等下一点提醒我喝牛奶")
        assertNull(bare?.date)
        assertNull(bare?.period)
        assertEquals(1, bare?.hour)
        assertEquals("喝牛奶", bare?.label)
    }

    @Test
    fun resolverArmsOnlyUnambiguousTimes() {
        val now = Instant.parse("2026-10-30T02:00:00Z").toEpochMilliseconds() // 10:00 上海

        val tomorrowMorning = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("明天早上7点叫我起床")!!,
            now,
            zone,
        )
        assertEquals(
            Instant.parse("2026-10-30T23:00:00Z").toEpochMilliseconds(), // 次日 07:00 上海
            (tomorrowMorning as ReminderResolution.Arm).triggerAt,
        )

        val afternoon = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("下午三点提醒我开会")!!,
            now,
            zone,
        )
        assertEquals(
            Instant.parse("2026-10-30T07:00:00Z").toEpochMilliseconds(), // 当天 15:00 上海
            (afternoon as ReminderResolution.Arm).triggerAt,
        )

        val duration = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("10分钟后提醒我喝水")!!,
            now,
            zone,
        )
        assertEquals(
            now + 10 * 60_000L,
            (duration as ReminderResolution.Arm).triggerAt,
        )
    }

    @Test
    fun resolverAsksForBareClockInsteadOfRollingToTomorrow() {
        val now = Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds() // 12:38 上海
        val resolution = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("等下一点提醒我喝牛奶")!!,
            now,
            zone,
        )
        val ask = resolution as ReminderResolution.Ask
        assertEquals(2, ask.candidates.size)
        assertEquals(
            listOf(
                Instant.parse("2026-12-06T05:00:00Z").toEpochMilliseconds(), // 今天 13:00
                Instant.parse("2026-12-06T17:00:00Z").toEpochMilliseconds(), // 明天 01:00
            ),
            ask.candidates.map { it.triggerAt },
        )
        // 问句只留口语读法：下午 1 点 / 凌晨 1 点。带括号的 24 小时读法被判像系统提示音。
        assertTrue(ask.question.contains("下午"), ask.question)
        assertTrue(ask.question.contains("凌晨"), ask.question)
    }

    @Test
    fun resolverAsksWhenExplicitTodayAlreadyPassed() {
        val now = Instant.parse("2026-12-06T08:00:00Z").toEpochMilliseconds() // 16:00 上海
        val resolution = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("今天下午3点提醒我喝水")!!,
            now,
            zone,
        )
        val ask = resolution as ReminderResolution.Ask
        assertEquals(
            listOf(Instant.parse("2026-12-07T07:00:00Z").toEpochMilliseconds()), // 明天 15:00
            ask.candidates.map { it.triggerAt },
        )
    }

    @Test
    fun resolverRejectsOutOfRangeDuration() {
        val now = Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds()
        val resolution = ReminderResolver.resolve(
            ReminderSlotParser.parseRequest("300分钟后提醒我喝水")!!,
            now,
            zone,
        )
        assertTrue(resolution is ReminderResolution.Reject)
    }

    /** 「下周三」还没实现：不能按今天/明天硬排，先问清楚。 */
    @Test
    fun resolverAsksForUnsupportedDate() {
        val now = Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds()
        val draft = ReminderSlotParser.parseRequest("下周三下午三点提醒我开会")
        assertTrue(draft?.needsExplicitDate == true)
        val resolution = ReminderResolver.resolve(draft, now, zone)
        val ask = resolution as ReminderResolution.Ask
        // 问句会原样出现在聊天里，末句原来是「……能说成「明天下午三点」这样吗？」，
        // 盲审判它像系统提示音。现在只问该问的那一件事。
        assertTrue(ask.question.contains("几号"), ask.question)
        assertTrue(ask.question.endsWith("？"), "问句就该以问号收")
    }

    /** 「夜里一点」是明确的凌晨，不需要再问上午下午。 */
    @Test
    fun parsesNightAsEarlyMorning() {
        val now = Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds() // 12:38
        val draft = ReminderSlotParser.parseRequest("夜里一点提醒我吃药")
        assertEquals(ReminderPeriod.EARLY_MORNING, draft?.period)
        val resolution = ReminderResolver.resolve(draft!!, now, zone)
        assertEquals(
            Instant.parse("2026-12-06T17:00:00Z").toEpochMilliseconds(), // 明天 01:00
            (resolution as ReminderResolution.Arm).triggerAt,
        )
    }

    @Test
    fun cancelIntentDoesNotSwallowCalendarTalk() {
        assertTrue(!ReminderSlotParser.hasCancelIntent("取消明天的会议"))
        assertTrue(ReminderSlotParser.hasCancelIntent("取消提醒"))
        assertTrue(ReminderSlotParser.hasCancelIntent("算了"))
    }

    /** 复现用户反馈：第一轮问清楚，第二轮只排一个 13:00，卡片时间也是今天。 */
    @Test
    fun facadeAsksThenArmsAfterClarification() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds())
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        val first = facade.respond(session.id, "等下一点提醒我喝牛奶").toList()

        // 关键：只问，不排。
        assertEquals(0, executor.timerCalls)
        assertNull(executor.lastTriggerAt)
        assertTrue(first.none { it is AgentEvent.ActionCardCommitted })
        val question = first.filterIsInstance<AgentEvent.BubbleCommitted>().single().message.content
        assertTrue(question.contains("下午"), question)
        assertTrue(question.contains("凌晨"), question)

        val second = facade.respond(session.id, "今天下午一点").toList()

        assertEquals(1, executor.timerCalls)
        assertEquals(
            Instant.parse("2026-12-06T05:00:00Z").toEpochMilliseconds(),
            executor.lastTriggerAt,
        )
        assertEquals("喝牛奶", executor.lastLabel)
        val card = second.filterIsInstance<AgentEvent.ActionCardCommitted>().single().message
        val payload = assertNotNull(MessageProjection.actionCard(card))
        assertEquals(ActionCardKind.TIMER, payload.kind)
        assertEquals(ActionCardState.SUCCESS, payload.state)
        assertEquals("今天 13:00", payload.timeText)
        assertEquals("喝牛奶", payload.subject)
        // 模型看到的是绝对时间，不会再说错。
        assertTrue(model.prompts.last().allContent().contains("今天 13:00"))
    }

    /** 「今天下午四点」是新请求；同一个事项要替换旧闹钟，而不是并存两个。 */
    @Test
    fun facadeReplacesExistingTimerForSameSubject() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:00:00Z").toEpochMilliseconds()) // 12:00
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        facade.respond(session.id, "今天下午三点提醒我喝水").toList()
        assertEquals(
            Instant.parse("2026-12-06T07:00:00Z").toEpochMilliseconds(), // 15:00
            executor.lastTriggerAt,
        )

        facade.respond(session.id, "今天下午四点提醒我喝水").toList()
        assertEquals(
            Instant.parse("2026-12-06T08:00:00Z").toEpochMilliseconds(), // 16:00
            executor.lastTriggerAt,
        )
        assertEquals(2, executor.timerCalls)
        assertTrue(9000 in executor.cancelled)

        val cards = conversations.messages.mapNotNull { MessageProjection.actionCard(it) }
            .filter { it.kind == ActionCardKind.TIMER }
        assertEquals(2, cards.size)
        assertEquals(1, cards.count { it.state == ActionCardState.SUCCESS })
        assertEquals(1, cards.count { it.state == ActionCardState.CANCELLED })
    }

    @Test
    fun facadeCancelsActiveTimerByChat() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:00:00Z").toEpochMilliseconds())
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        facade.respond(session.id, "今天下午三点提醒我喝水").toList()
        val armed = executor.cancelled.toList()

        val events = facade.respond(session.id, "取消提醒").toList()

        assertTrue(executor.cancelled.size > armed.size)
        assertTrue(events.any { it is AgentEvent.BubbleCommitted })
        val cards = conversations.messages.mapNotNull { MessageProjection.actionCard(it) }
            .filter { it.kind == ActionCardKind.TIMER }
        assertEquals(1, cards.size)
        assertEquals(ActionCardState.CANCELLED, cards.single().state)
    }

    /** 没有事项名的新提醒不能把别的提醒一起顶掉。 */
    @Test
    fun facadeKeepsOtherRemindersWhenNewOneHasNoLabel() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:00:00Z").toEpochMilliseconds())
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        facade.respond(session.id, "今天下午三点提醒我喝水").toList()
        facade.respond(session.id, "今天下午四点提醒我").toList()

        assertTrue(executor.cancelled.isEmpty())
        assertEquals(2, executor.timerCalls)
        val cards = conversations.messages.mapNotNull { MessageProjection.actionCard(it) }
            .filter { it.kind == ActionCardKind.TIMER }
        assertEquals(2, cards.size)
        assertEquals(2, cards.count { it.state == ActionCardState.SUCCESS })
    }

    /** 问过之后说「取消」，不能留下 pending 让下一句普通闲聊突然落一个闹钟。 */
    @Test
    fun facadeBareCancelDropsPendingQuestion() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:38:13Z").toEpochMilliseconds())
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        facade.respond(session.id, "等下一点提醒我喝牛奶").toList()
        facade.respond(session.id, "取消").toList()
        facade.respond(session.id, "今天下午一点").toList()

        assertEquals(0, executor.timerCalls)
        assertNull(executor.lastTriggerAt)
    }

    /** 下一轮闲聊也应该看到"还挂着的提醒"，模型才不会重复排、也不会假装排了。 */
    @Test
    fun promptCarriesActiveRemindersAndNoFalseClaimRule() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T04:00:00Z").toEpochMilliseconds())
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        facade.respond(session.id, "今天下午三点提醒我喝水").toList()
        facade.respond(session.id, "今天天气不错").toList()

        val prompt = model.prompts.last().allContent()
        assertTrue(prompt.contains("【还挂着的提醒】"))
        assertTrue(prompt.contains("喝水：今天 15:00"))
        assertTrue(model.prompts.last().system.contains("没有【刚刚的事】时"))
    }

    /** 「今天下」是输入法截断的「今天下午」，只在澄清回答里容忍，普通请求仍然严格。 */
    @Test
    fun parsesTruncatedPeriodAnswer() {
        val draft = ReminderSlotParser.parseAnswer("啊，今天下。")
        assertEquals(ReminderDate.TODAY, draft?.date)
        assertEquals(ReminderPeriod.AFTERNOON, draft?.period)

        val tomorrowEvening = ReminderSlotParser.parseAnswer("明天晚")
        assertEquals(ReminderDate.TOMORROW, tomorrowEvening?.date)
        assertEquals(ReminderPeriod.EVENING, tomorrowEvening?.period)

        // 普通新请求不猜：「今天下」「明天晚」都不是完整时段词。
        assertNull(ReminderSlotParser.parseTime("今天下"))
        assertNull(ReminderSlotParser.parseTime("明天晚"))

        // 只是「今天下雨」不能当成下午。
        assertNull(ReminderSlotParser.parseAnswer("今天下雨"))
    }

    /**
     * 复现用户反馈：
     * 「五点钟的时候提醒我一下…」→ 问今天 17:00 还是明天 05:00；
     * 回答「啊，今天下。」→ 必须真的排上 17:00 并生成卡片。
     */
    @Test
    fun facadeAcceptsTruncatedClarificationAndCreatesCard() = runTest {
        val time = FakeTime(Instant.parse("2026-12-06T07:40:00Z").toEpochMilliseconds()) // 15:40
        val conversations = FakeConversationRepository()
        val executor = FakeToolExecutor()
        val model = FakeLanguageModel(configured = true)
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = reminderFacade(time, conversations, executor, model)

        val first = facade.respond(
            session.id,
            "五点钟的时候提醒我一下，我要换床单、被套之类的。",
        ).toList()

        assertEquals(0, executor.timerCalls)
        val question = first.filterIsInstance<AgentEvent.BubbleCommitted>().single().message.content
        assertTrue(question.contains("下午"), question)
        assertTrue(question.contains("凌晨"), question)

        val second = facade.respond(session.id, "啊，今天下。").toList()

        assertEquals(1, executor.timerCalls)
        assertEquals(
            Instant.parse("2026-12-06T09:00:00Z").toEpochMilliseconds(), // 17:00 +08
            executor.lastTriggerAt,
        )
        val card = second.filterIsInstance<AgentEvent.ActionCardCommitted>().single().message
        val payload = assertNotNull(MessageProjection.actionCard(card))
        assertEquals(ActionCardKind.TIMER, payload.kind)
        assertEquals(ActionCardState.SUCCESS, payload.state)
        assertEquals("今天 17:00", payload.timeText)
        assertEquals("换床单、被套之类的", payload.subject)
    }

    private fun reminderFacade(
        time: FakeTime,
        conversations: FakeConversationRepository,
        executor: FakeToolExecutor,
        model: FakeLanguageModel,
    ): DefaultAgentFacade {
        val memories = FakeMemoryRepository()
        val personas = FakePersonaRepository()
        val extractor = MemoryCandidateExtractor()
        val writer = MemoryWriter(memories, time)
        val promptBuilder = PromptBuilder()
        return DefaultAgentFacade(
            conversationRepository = conversations,
            personaRepository = personas,
            languageModel = model,
            perceptionEngine = RuleBasedPerceptionEngine(),
            memoryGateway = MemoryGateway(memories, time),
            policyPlanner = PolicyPlanner { NEUTRAL_VARIANCE },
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
            reminderZone = zone,
        )
    }
}
