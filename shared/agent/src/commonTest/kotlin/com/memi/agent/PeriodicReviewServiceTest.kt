package com.memi.agent

import com.memi.agent.review.PeriodicReviewService
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class PeriodicReviewServiceTest {

    @Test
    fun `weekly review counts turns and active days`() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("s", time.current)
        conversations.appendMessage(
            ChatMessage(
                id = "m1",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "今天有点累",
                createdAt = time.current - 2 * DAY_MS,
            ),
        )
        conversations.appendMessage(
            ChatMessage(
                id = "m2",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "周末去爬山",
                createdAt = time.current - DAY_MS,
            ),
        )

        val text = PeriodicReviewService(conversations, memories, time).weekly()

        assertTrue(text.contains("2 轮"), text)
        assertTrue(text.contains("2 天"), text)
    }

    @Test
    fun `empty week stays gentle`() = runTest {
        val text = PeriodicReviewService(
            FakeConversationRepository(),
            FakeMemoryRepository(),
            FakeTime(),
        ).monthly()

        assertTrue(text.contains("还没怎么聊"), text)
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
