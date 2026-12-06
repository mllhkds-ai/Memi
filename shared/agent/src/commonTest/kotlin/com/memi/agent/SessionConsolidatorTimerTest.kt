package com.memi.agent

import com.memi.agent.goal.GoalDueParser
import com.memi.agent.goal.GoalMiner
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionConsolidatorTimerTest {

    @Test
    fun `timer turn is not sent to goal miner`() = runTest {
        val time = FakeTime(1_700_000_000_000L)
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("测试会话", time.nowMillis())
        conversations.appendMessage(
            ChatMessage(
                id = "m1",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "一分钟后提醒我喝水。",
                createdAt = time.nowMillis(),
                turnId = "t1",
            ),
        )
        conversations.appendMessage(
            ChatMessage(
                id = "m2",
                sessionId = session.id,
                role = MessageRole.ASSISTANT,
                content = "好，一分钟后提醒你喝水。",
                createdAt = time.nowMillis(),
                turnId = "t1",
            ),
        )

        val goals = FakeGoalRepository()
        val model = FakeLanguageModel(configured = true).apply {
            completionOverride = """{"items":[{"title":"喝水","source":"self"}]}"""
        }
        val consolidator = SessionConsolidator(
            conversationRepository = conversations,
            memoryRepository = memories,
            languageModel = model,
            promptBuilder = PromptBuilder(),
            extractor = MemoryCandidateExtractor(),
            memoryWriter = MemoryWriter(memories, time),
            time = time,
            goalMiner = GoalMiner(model, goals, GoalDueParser(time), time),
        )

        consolidator.consolidate(session.id)

        assertEquals(0, goals.open().size, "计时器请求不该进入目标账本")
    }
}
