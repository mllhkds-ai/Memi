package com.memi.agent

import com.memi.agent.review.ReviewMaterialBuilder
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MessageRole
import com.memi.domain.review.ReviewPeriod
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ReviewMaterialBuilderTest {

    @Test
    fun `burst messages count as one turn`() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("s", time.current)
        listOf("我回来了", "今天有点累", "先不说了").forEachIndexed { index, text ->
            conversations.appendMessage(
                ChatMessage(
                    id = "m$index",
                    sessionId = session.id,
                    role = MessageRole.USER,
                    content = text,
                    createdAt = time.current + index * 1_000L,
                    turnId = "turn-1",
                    burstIndex = index,
                ),
            )
        }

        val material = ReviewMaterialBuilder(conversations, memories, time)
            .build(ReviewPeriod.DAY)

        assertEquals(1, material.userTurns, "连发的三条应只算一轮")
        assertEquals(1, material.activeDays)
    }
}
