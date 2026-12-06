package com.memi.agent

import com.memi.agent.core.DefaultAgentFacade
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.perception.Intent
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.planning.CalendarIntentParser
import com.memi.agent.planning.CalendarWriteIntentParser
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.reminder.ReminderSlotParser
import com.memi.agent.routing.RouteGate
import com.memi.agent.routing.RoutedTool
import com.memi.agent.routing.SemanticRouter
import com.memi.agent.skill.BuiltInSkills
import com.memi.agent.skill.DailyReviewService
import com.memi.agent.validation.PersonaValidator
import com.memi.agent.generation.PromptBuilder
import com.memi.domain.agent.AgentEvent
import com.memi.domain.skill.SkillManifest
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 50 条输入语义评测集。
 *
 * 它只做两件能离线验证的事：
 * 1. 规则层到底覆盖了哪些说法（这是真实的产品指标，不依赖网络）；
 * 2. 规则没覆盖的说法，经路由分类后能否正确落到工具/技能上。
 *
 * 真实分类准确率必须拿这份语料对线上模型跑（需要 API Key），单元测试里用标注结果代替，
 * 校验的是「路由 → 执行」这段管线，不是模型本身。
 */
class SemanticRouteEvalTest {

    private enum class Rule { TIMER, CALENDAR, WRITE, REVIEW, MEMORY, NONE }

    private data class Case(
        val text: String,
        val rule: Rule,
        val intent: Intent = Intent.SMALL_TALK,
        val tool: RoutedTool? = null,
        val minutes: Int? = null,
        val label: String? = null,
        val skills: List<String> = emptyList(),
        val timeExpr: String? = null,
    )

    private val cases = listOf(
        // 规则覆盖：计时器（8）
        Case("10分钟后提醒我喝水", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 10, "喝水"),
        Case("半小时后叫我", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 30),
        Case("一个半小时后提醒我开会", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 90, "开会"),
        Case("2小时后提醒我吃药", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 120, "吃药"),
        Case("30分钟倒计时", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 30),
        Case("设个10分钟的计时器", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 10),
        Case("20分钟后提醒我关火", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 20, "关火"),
        Case("1小时后提醒我休息一下", Rule.TIMER, Intent.TASK_REQUEST, RoutedTool.TIMER, 60, "休息一下"),

        // 规则覆盖：日程查询（8）
        Case("今天有什么安排", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("明天有会吗", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("本周安排", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("看看下周的日程", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("后天有什么会议", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("今天有哪些日程", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("这周还有会议吗", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("明天有什么安排", Rule.CALENDAR, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),

        // 规则覆盖：写日历（6），永远走确认流程
        Case("帮我约明天下午3点牙医", Rule.WRITE, Intent.TASK_REQUEST),
        Case("帮我安排下周一上午10点开会", Rule.WRITE, Intent.TASK_REQUEST),
        Case("新建日程：明天9点体检", Rule.WRITE, Intent.TASK_REQUEST),
        Case("添加到日历，后天下午2点交材料", Rule.WRITE, Intent.TASK_REQUEST),
        Case("加个日程，周五晚上7点吃饭", Rule.WRITE, Intent.TASK_REQUEST),
        Case("帮我约下周三下午4点理发", Rule.WRITE, Intent.TASK_REQUEST),

        // 规则覆盖：回顾（5）。后两条是关键词误命中，记录现状（路由只在规则不命中时才跑）
        Case("回顾一下今天", Rule.REVIEW, Intent.TASK_REQUEST, RoutedTool.DAILY_REVIEW, skills = listOf("daily_review")),
        Case("今天过得怎么样", Rule.REVIEW, Intent.QUESTION, RoutedTool.DAILY_REVIEW, skills = listOf("daily_review")),
        Case("睡前陪我聊两句", Rule.REVIEW, Intent.SHARE_FEELING),
        Case("这周过得真快", Rule.REVIEW, Intent.SHARE_FEELING),
        Case("帮我总结今天的事", Rule.REVIEW, Intent.TASK_REQUEST, RoutedTool.DAILY_REVIEW, skills = listOf("daily_review")),

        // 规则覆盖：记忆（5）
        Case("你还记得我上次说的吗", Rule.MEMORY, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),
        Case("上次那家店叫什么", Rule.MEMORY, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),
        Case("我们聊过这个", Rule.MEMORY, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),
        Case("翻到以前的照片了", Rule.MEMORY, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),
        Case("记得那次旅行吗", Rule.MEMORY, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),

        // 规则盲区：需要语义路由（18）
        Case("过一会儿叫我喝点水", Rule.TIMER, Intent.TASK_REQUEST),
        Case("晚点提醒我站起来走走", Rule.TIMER, Intent.TASK_REQUEST),
        Case("明天早上7点叫我起床", Rule.TIMER, Intent.TASK_REQUEST),
        Case("下周要开会吗", Rule.NONE, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("明天下午的会帮我看看", Rule.NONE, Intent.QUESTION, RoutedTool.CALENDAR_QUERY),
        Case("帮我总结下今天", Rule.NONE, Intent.TASK_REQUEST, RoutedTool.DAILY_REVIEW, skills = listOf("daily_review")),
        Case("我是不是说过喜欢咖啡", Rule.NONE, Intent.MEMORY_QUERY, skills = listOf("memory_companion")),
        Case("老板今天找我谈话", Rule.NONE, Intent.SHARE_FEELING),
        Case("我不想上班了", Rule.NONE, Intent.SHARE_FEELING),
        Case("算了，不说了", Rule.NONE, Intent.SMALL_TALK),
        Case("你好呀", Rule.NONE, Intent.GREETING),
        Case("晚安", Rule.NONE, Intent.FAREWELL),
        Case("我今天有点焦虑", Rule.NONE, Intent.SHARE_FEELING),
        Case("你叫什么名字", Rule.NONE, Intent.QUESTION),
        Case("别提醒我喝水", Rule.NONE, Intent.SMALL_TALK),
        Case("取消刚才那个提醒", Rule.NONE, Intent.TASK_REQUEST),
        Case("我跑了半小时，累死了", Rule.NONE, Intent.SHARE_FEELING),
        Case("最近老是失眠", Rule.NONE, Intent.SHARE_FEELING),
    )

    @Test
    fun corpusSizeIsFifty() {
        assertEquals(50, cases.size)
    }

    @Test
    fun ruleLayerCoversTheDeterministicHalf() {
        cases.forEach { case ->
            assertEquals(case.rule, ruleOf(case.text), "规则判定不一致：${case.text}")
        }
    }

    @Test
    fun negationAndPastEventsNeverTriggerTools() {
        listOf("别提醒我喝水", "取消刚才那个提醒", "我跑了半小时，累死了").forEach { text ->
            assertNull(CalendarWriteIntentParser.parse(text, NOW), text)
            assertNull(ReminderSlotParser.parseRequest(text), text)
        }
    }

    @Test
    fun routerFillsGapsBelowTheRuleLayer() = runTest {
        val gaps = cases.filter { it.rule == Rule.NONE && (it.tool != null || it.skills.isNotEmpty()) }

        gaps.forEach { case ->
            val model = FakeLanguageModel(configured = true, completionOverride = routeJson(case))
            val executor = FakeToolExecutor()
            val audit = FakeAgentAuditRepository()
            val conversations = FakeConversationRepository()
            val session = conversations.createSession("新的对话", NOW)
            val facade = evalFacade(model, executor, conversations, audit)
            val events = facade.respond(session.id, case.text).toList()

            assertTrue(events.any { it is AgentEvent.BubbleCommitted }, "没有完成：${case.text}")
            when (case.tool) {
                RoutedTool.TIMER -> {
                    val expected = case.minutes?.let { NOW + it * 60_000L }
                    if (expected != null) {
                        assertEquals(expected, executor.lastTriggerAt, "提醒时刻不对：${case.text}")
                    } else {
                        assertNotNull(executor.lastTriggerAt, "没有排提醒：${case.text}")
                    }
                    assertEquals(case.label, executor.lastLabel, "提醒文案不对：${case.text}")
                }

                RoutedTool.CALENDAR_QUERY -> {
                    assertTrue(executor.lastCalendarRange != null, "没有查日历：${case.text}")
                }

                RoutedTool.DAILY_REVIEW -> {
                    assertTrue(
                        audit.recorded.any { it.toolId == "review.today" },
                        "没有生成回顾：${case.text}",
                    )
                }

                RoutedTool.INSIGHT -> {
                    assertTrue(
                        audit.recorded.any { it.toolId == "insight.summary" },
                        "没有读生活观察：${case.text}",
                    )
                }

                RoutedTool.NOTIFICATION -> {
                    assertTrue(
                        audit.recorded.any { it.toolId == "notification.summary" },
                        "没有读通知摘要：${case.text}",
                    )
                }

                null -> {
                    assertNull(executor.lastTriggerAt, "不该设计时器：${case.text}")
                    assertNull(executor.lastCalendarRange, "不该查日历：${case.text}")
                }
            }
            case.skills.forEach { skillId ->
                assertTrue(
                    events.filterIsInstance<AgentEvent.SkillActivated>().any { it.skillId == skillId },
                    "技能没有激活：$skillId（${case.text}）",
                )
            }
        }
    }

    @Test
    fun routeGateSkipsSmallTalkButLetsRequestsThrough() {
        listOf(
            "今天有点累",
            "我升职了",
            "晚安",
            "算了，不说了",
            "老板今天找我谈话",
            "我跑了半小时，累死了",
            "最近老是失眠",
        ).forEach { text ->
            assertFalse(RouteGate.shouldRoute(text), "闲聊不该触发分类：$text")
        }

        listOf(
            "过一会儿叫我喝点水",
            "晚点提醒我站起来走走",
            "下周要开会吗",
            "帮我总结下今天",
            "我是不是说过喜欢咖啡",
            "明天下午的会帮我看看",
        ).forEach { text ->
            assertTrue(RouteGate.shouldRoute(text), "请求应该触发分类：$text")
        }
    }

    @Test
    fun routerIsSkippedWhenRulesAlreadyDecided() = runTest {
        val model = FakeLanguageModel(configured = true)
        val executor = FakeToolExecutor()
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("新的对话", NOW)
        val facade = evalFacade(model, executor, conversations, FakeAgentAuditRepository())

        facade.respond(session.id, "10分钟后提醒我喝水").toList()

        assertEquals(NOW + 10 * 60_000L, executor.lastTriggerAt)
        // 规则命中时不该再花一次分类调用。
        assertEquals(0, model.completeCalls)
    }

    private fun ruleOf(text: String): Rule = when {
        CalendarWriteIntentParser.parse(text, NOW) != null -> Rule.WRITE
        ReminderSlotParser.parseRequest(text) != null -> Rule.TIMER
        CalendarIntentParser.parse(text, NOW) != null -> Rule.CALENDAR
        keywordHit(BuiltInSkills.dailyReview, text) -> Rule.REVIEW
        keywordHit(BuiltInSkills.memoryCompanion, text) -> Rule.MEMORY
        else -> Rule.NONE
    }

    private fun keywordHit(skill: SkillManifest, text: String): Boolean {
        val normalized = text.lowercase()
        return skill.triggers.any { it.lowercase() in normalized }
    }

    private fun routeJson(case: Case): String {
        val skills = case.skills.joinToString(separator = ",", prefix = "[", postfix = "]") { "\"$it\"" }
        val tool = when {
            case.tool == null -> "null"
            case.tool == RoutedTool.TIMER -> {
                val expr = case.timeExpr
                    ?: case.minutes?.let { "${it}分钟后" }
                    ?: "10分钟后"
                val labelPart = case.label?.let { ",\"label\":\"$it\"" }.orEmpty()
                "{\"name\":\"timer\",\"time_expr\":\"$expr\"$labelPart}"
            }

            else -> "{\"name\":\"${case.tool.id}\"}"
        }
        return "{\"intent\":\"${case.intent.name}\",\"skills\":$skills,\"tool\":$tool," +
            "\"confidence\":0.9,\"reason\":\"eval\"}"
    }

    private fun evalFacade(
        model: FakeLanguageModel,
        executor: FakeToolExecutor,
        conversations: FakeConversationRepository,
        audit: FakeAgentAuditRepository,
    ): DefaultAgentFacade {
        val time = FakeTime(NOW)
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
            dailyReviewService = DailyReviewService(conversations, memories, time),
            auditRepository = audit,
            semanticRouter = SemanticRouter(model),
            reminderZone = TimeZone.of("Asia/Shanghai"),
        )
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
