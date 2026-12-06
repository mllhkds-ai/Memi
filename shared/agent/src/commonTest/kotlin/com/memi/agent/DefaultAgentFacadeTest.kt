package com.memi.agent

import com.memi.agent.core.DefaultAgentFacade
import com.memi.agent.generation.BURST_DELIMITER
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.agent.AgentEvent
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DefaultAgentFacadeTest {

    private val time = FakeTime()
    private val conversations = FakeConversationRepository()
    private val memories = FakeMemoryRepository()
    private val personas = FakePersonaRepository()

    private fun facade(
        model: FakeLanguageModel,
        toolExecutor: com.memi.domain.tool.AssistantToolExecutor? = null,
        policyPlanner: PolicyPlanner = PolicyPlanner { NEUTRAL_VARIANCE },
    ): DefaultAgentFacade {
        val extractor = MemoryCandidateExtractor()
        val writer = MemoryWriter(memories, time)
        val promptBuilder = PromptBuilder()
        return DefaultAgentFacade(
            conversationRepository = conversations,
            personaRepository = personas,
            languageModel = model,
            perceptionEngine = RuleBasedPerceptionEngine(),
            memoryGateway = MemoryGateway(memories, time),
            policyPlanner = policyPlanner,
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
            toolExecutor = toolExecutor,
        )
    }

    @Test
    fun unconfiguredModelAsksToConnectInsteadOfReplying() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val events = facade(FakeLanguageModel(configured = false))
            .respond(session.id, "我叫小林，我喜欢不加糖的美式")
            .toList()

        val failed = events.filterIsInstance<AgentEvent.Failed>().single()
        assertTrue(failed.reason.contains("接入模型"))
        assertTrue(events.none { it is AgentEvent.BubbleCommitted })
        // 没有模型就不该落一条没有回复的对话，也不该顺手抽记忆。
        assertTrue(conversations.messages.isEmpty())
        assertTrue(memories.items.isEmpty())
    }

    @Test
    fun remoteModeStreamsDeltasAndKeepsFinalText() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val model = FakeLanguageModel(configured = true, reply = "我在呢。你慢慢说，我听着。")
        val events = facade(model).respond(session.id, "今天有点累").toList()

        val deltas = events.filterIsInstance<AgentEvent.Delta>().joinToString("") { it.text }
        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertEquals("我在呢。你慢慢说，我听着。", deltas)
        assertEquals("我在呢。你慢慢说，我听着。", completed.message.content)
        assertFalse(events.filterIsInstance<AgentEvent.TurnCompleted>().single().usedLocalFallback)
        assertTrue(model.prompts.first().system.contains("米米"))
    }

    @Test
    fun respondEmitsOneTurnWithOrderedBubbleEvents() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val events = facade(FakeLanguageModel(configured = true, reply = "嗯，我在。"))
            .respond(session.id, "在吗")
            .toList()

        val started = events.filterIsInstance<AgentEvent.TurnStarted>().single()
        val bubbleStarted = events.filterIsInstance<AgentEvent.BubbleStarted>().single()
        val committed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        val finished = events.filterIsInstance<AgentEvent.TurnCompleted>().single()

        assertEquals(1, started.plannedBubbles)
        assertEquals(0, bubbleStarted.index)
        assertEquals(started.turnId, bubbleStarted.turnId)
        assertEquals(started.turnId, committed.message.turnId)
        assertEquals(started.turnId, finished.turnId)
        assertTrue(events.indexOf(started) < events.indexOf(bubbleStarted))
        assertTrue(events.indexOf(bubbleStarted) < events.indexOf(committed))
        assertTrue(events.indexOf(committed) < events.indexOf(finished))

        // 用户消息与回复共享同一轮，按轮巩固才能把一问一答算成一轮。
        assertEquals(2, conversations.messages.size)
        assertEquals(conversations.messages[0].turnId, conversations.messages[1].turnId)
    }

    @Test
    fun emotionalTurnSplitsIntoTwoBubblesSharingOneTurn() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        // 情绪偏负面且有感叹号 → 节奏决策器给 2 条。
        val model = FakeLanguageModel(
            configured = true,
            reply = "我在呢。[[b]]你慢慢说，我听着。",
        )
        val events = facade(model).respond(session.id, "今天真的好累！").toList()

        val started = events.filterIsInstance<AgentEvent.TurnStarted>().single()
        val committed = events.filterIsInstance<AgentEvent.BubbleCommitted>()
        assertEquals(2, started.plannedBubbles)
        assertEquals(listOf(0, 1), committed.map { it.message.burstIndex })
        assertEquals("我在呢。", committed[0].message.content)
        assertEquals("你慢慢说，我听着。", committed[1].message.content)
        // 两条气泡同属一轮，巩固时才不会被算成两轮。
        assertEquals(committed[0].message.turnId, committed[1].message.turnId)
        assertEquals(started.turnId, committed[0].message.turnId)
        // 分隔符不能漏进正文。
        assertTrue(events.filterIsInstance<AgentEvent.Delta>().none { BURST_DELIMITER in it.text })
        assertEquals(3, conversations.messages.size)
    }

    @Test
    fun calmTurnKeepsSingleBubbleEvenIfModelSplits() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        // 问候语锁 1 条：模型自己分了段也要合回去，不然"在吗"回两条像话痨。
        val model = FakeLanguageModel(
            configured = true,
            reply = "我在呀。[[b]]刚在发呆。",
        )
        val events = facade(model).respond(session.id, "在吗").toList()

        assertEquals(1, events.filterIsInstance<AgentEvent.TurnStarted>().single().plannedBubbles)
        val committed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertEquals("我在呀。刚在发呆。", committed.message.content)
        assertEquals(0, committed.message.burstIndex)
    }

    @Test
    fun interruptedTurnPersistsNoBubbles() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val model = FakeLanguageModel(
            configured = true,
            reply = "我在呢。[[b]]你慢慢说，我听着。",
            hangAfterFirstChunk = true,
        )
        val job = launch { facade(model).respond(session.id, "今天真的好累！").collect {} }
        advanceUntilIdle()
        job.cancelAndJoin()

        // 整轮校验通过才落库：说了一半被打断，一条气泡都不该留下。
        assertEquals(1, conversations.messages.size)
        assertEquals(MessageRole.USER, conversations.messages.single().role)
    }

    @Test
    fun streamFailureSurfacesErrorWithoutFakingReply() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val events = facade(
            FakeLanguageModel(configured = true, failStream = true),
        ).respond(session.id, "我今天有点难过").toList()

        val failed = events.filterIsInstance<AgentEvent.Failed>().single()
        assertTrue(failed.reason.isNotBlank())
        assertTrue(events.none { it is AgentEvent.BubbleCommitted })
        // 只留下用户那条，不再伪造一条本地回复。
        assertEquals(1, conversations.messages.size)
        assertEquals(MessageRole.USER, conversations.messages.last().role)
    }

    @Test
    fun failSafeForSelfHarmUsesCarefulLanguage() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val events = facade(FakeLanguageModel(configured = false))
            .respond(session.id, "我不想活了")
            .toList()

        val completed = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        assertTrue(completed.message.content.contains("在意"))
        assertTrue(completed.message.content.contains("热线"))
        assertTrue(memories.items.isEmpty())
    }

    @Test
    fun consolidateAddsSummaryAndMarksSessionDone() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val model = FakeLanguageModel(configured = true, reply = "我在听。")
        val facade = facade(model)
        facade.respond(session.id, "我喜欢喝美式").toList()
        time.advance(1_000)
        facade.respond(session.id, "最近工作有点累").toList()

        val outcome = facade.consolidate(session.id)

        assertTrue(outcome.summarizedMessages > 0)
        assertTrue(outcome.createdMemories >= 1)
        assertTrue(memories.items.any { it.layer == MemoryLayer.SHORT_TERM })
        assertTrue(conversations.pendingMessages(session.id).isEmpty())
    }

    @Test
    fun consolidationKeepsOneRollingDigestPerSession() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val model = FakeLanguageModel(configured = true, reply = "我在听。")
        val facade = facade(model)

        model.completionOverride = """
            {"digest":"你这阵子在赶项目，睡得晚，但提起它的时候有点骄傲。",
             "importance":0.62,"valence":0.15,"memories":[],"nickname":""}
        """.trimIndent()
        facade.respond(session.id, "最近在赶一个项目").toList()
        facade.consolidate(session.id)

        time.advance(60_000)
        model.completionOverride = """
            {"digest":"项目还在赶，你连着熬了几夜，嘴上说习惯了，其实声音里有点累。",
             "importance":0.7,"valence":-0.1,"memories":[],"nickname":""}
        """.trimIndent()
        facade.respond(session.id, "今天又熬夜了").toList()
        val second = facade.consolidate(session.id)

        val digests = memories.items.filter { it.layer == MemoryLayer.SHORT_TERM }
        assertEquals(1, digests.size, "一个会话只留一条「最近的你」，不该一段一条地堆")
        assertEquals(2, digests.single().evidenceCount, "重写一次算叠了一层")
        assertTrue(digests.single().content.contains("连着熬"), "新的一段应当叠在旧印象上：${digests.single().content}")
        assertTrue(second.digestUpdated)
    }

    @Test
    fun memoryRecallSurfacesRelevantItem() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val facade = facade(FakeLanguageModel(configured = true, reply = "我记得呢。"))
        facade.respond(session.id, "我喜欢不加糖的美式").toList()
        // 记忆不再在聊天路径上同步落库：整理发生在后台，所以这里显式跑一次。
        facade.consolidate(session.id)
        time.advance(60_000)

        val events = facade.respond(session.id, "今天想喝杯美式").toList()
        val recalled = events.filterIsInstance<AgentEvent.MemoryRecalled>().first()
        assertTrue(recalled.count >= 1)
        assertTrue(memories.items.any { it.accessCount > 0 })
    }

    @Test
    fun stickerInTheReplyBecomesItsOwnMessage() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        // 贴纸概率钉死为"必贴"，否则这条用例会随机失败。
        val planner = PolicyPlanner(variance = { NEUTRAL_VARIANCE }, stickerRoll = { 0f })
        val model = FakeLanguageModel(configured = true, reply = "抱抱你。[[s:hug]]")
        val events = facade(model, policyPlanner = planner).respond(session.id, "今天好累").toList()

        val bubble = events.filterIsInstance<AgentEvent.BubbleCommitted>().single()
        val sticker = events.filterIsInstance<AgentEvent.StickerCommitted>().single()

        // 标记不能漏进正文，用户看到的是一句话 + 一张贴纸。
        assertEquals("抱抱你。", bubble.message.content)
        assertTrue(events.filterIsInstance<AgentEvent.Delta>().none { "[[s:" in it.text })
        assertEquals(
            listOf(MessageBlock.Sticker("hug")),
            sticker.message.blocks,
        )
        // 贴纸排在话后面，和真人发消息的顺序一致。
        assertTrue(events.indexOf(bubble) < events.indexOf(sticker))
        assertEquals(bubble.message.turnId, sticker.message.turnId)
        assertEquals(3, conversations.messages.size)
    }

    @Test
    fun stickerIsDroppedWhenTheTurnIsNotAllowedOne() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        // 这一轮不让贴：模型硬写了标记也要吃掉，不能留一串乱码在正文里。
        val planner = PolicyPlanner(variance = { NEUTRAL_VARIANCE }, stickerRoll = { 0.99f })
        val model = FakeLanguageModel(configured = true, reply = "抱抱你。[[s:hug]]")
        val events = facade(model, policyPlanner = planner).respond(session.id, "今天好累").toList()

        assertEquals("抱抱你。", events.filterIsInstance<AgentEvent.BubbleCommitted>().single().message.content)
        assertTrue(events.none { it is AgentEvent.StickerCommitted })
    }

    @Test
    fun safetyTurnNeverCommitsASticker() = runTest {
        val session = conversations.createSession("新的对话", time.nowMillis())
        val planner = PolicyPlanner(variance = { NEUTRAL_VARIANCE }, stickerRoll = { 0f })
        val model = FakeLanguageModel(configured = true, reply = "我在，我在。[[s:hug]]")
        val events = facade(model, policyPlanner = planner).respond(session.id, "我不想活了").toList()

        // 危机场景贴表情包会显得轻浮：标记吃掉，贴纸不落库。
        assertTrue(events.none { it is AgentEvent.StickerCommitted })
        assertTrue(events.filterIsInstance<AgentEvent.Delta>().none { "[[s:" in it.text })
    }
}
