package com.memi.agent

import com.memi.agent.recollection.RecollectionWriter
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecollectionTest {

    private suspend fun seed(
        conversations: FakeConversationRepository,
        sessionId: String,
        count: Int,
        startAt: Long = 1_000L,
    ) {
        repeat(count) { index ->
            conversations.appendMessage(
                ChatMessage(
                    id = "m$index",
                    sessionId = sessionId,
                    role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT,
                    content = if (index % 2 == 0) "今天有点累，但想和你说说话 $index" else "嗯，我在听 $index",
                    createdAt = startAt + index,
                ),
            )
        }
    }

    @Test
    fun `a short stretch is not turned into a recollection`() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("和米米的对话", 0L)
        seed(conversations, session.id, count = 3)

        val writer = RecollectionWriter(
            conversationRepository = conversations,
            memoryRepository = FakeMemoryRepository(),
            recollectionRepository = FakeRecollectionRepository(),
            languageModel = FakeLanguageModel(configured = true),
            time = FakeTime(),
            zone = TimeZone.UTC,
        )

        assertNull(writer.generate())
    }

    @Test
    fun `llm result becomes a recollection and is absorbed as autobiography`() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("和米米的对话", 0L)
        seed(conversations, session.id, count = 16)

        val memories = FakeMemoryRepository()
        val recollections = FakeRecollectionRepository()
        val llm = FakeLanguageModel(
            configured = true,
            summary = """
                {"title":"加班后的那杯冰美式","summary":"你这几天连着加班，嘴上说没事，其实声音里有点累。我没有劝你振作，只是陪你把话说完。","highlights":["连着三天加班","还是点了不加糖的美式"]}
            """.trimIndent(),
        )

        val writer = RecollectionWriter(
            conversationRepository = conversations,
            memoryRepository = memories,
            recollectionRepository = recollections,
            languageModel = llm,
            time = FakeTime(),
            zone = TimeZone.UTC,
        )

        val result = assertNotNull(writer.generate())
        assertEquals("加班后的那杯冰美式", result.title)
        assertEquals(2, result.highlights.size)
        assertEquals(16, result.messageCount)
        assertEquals(1, recollections.items.size)

        val absorbed = memories.items.filter { it.layer == MemoryLayer.AUTOBIOGRAPHICAL }
        assertEquals(1, absorbed.size)
        assertTrue(absorbed.first().content.contains("冰美式"))
        assertNull(absorbed.first().ttlAt)
    }

    @Test
    fun `falls back to a local narrative without a configured model`() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("和米米的对话", 0L)
        seed(conversations, session.id, count = 16)

        val memories = FakeMemoryRepository()
        memories.insert(
            com.memi.domain.model.MemoryItem(
                id = "mem-1",
                layer = MemoryLayer.SEMANTIC,
                category = com.memi.domain.model.MemoryCategory.PREFERENCE,
                content = "喜欢不加糖的美式",
                createdAt = 1_004L,
                lastAccessedAt = 1_004L,
            ),
        )

        val recollections = FakeRecollectionRepository()
        val writer = RecollectionWriter(
            conversationRepository = conversations,
            memoryRepository = memories,
            recollectionRepository = recollections,
            languageModel = FakeLanguageModel(configured = false),
            time = FakeTime(),
            zone = TimeZone.UTC,
        )

        val result = assertNotNull(writer.generate())
        assertTrue(result.title.isNotBlank())
        assertTrue(result.summary.isNotBlank())
        assertEquals(1, recollections.items.size)
    }

    @Test
    fun `already recalled messages are not recounted`() = runTest {
        val conversations = FakeConversationRepository()
        val session = conversations.createSession("和米米的对话", 0L)
        seed(conversations, session.id, count = 16)

        val recollections = FakeRecollectionRepository()
        val writer = RecollectionWriter(
            conversationRepository = conversations,
            memoryRepository = FakeMemoryRepository(),
            recollectionRepository = recollections,
            languageModel = FakeLanguageModel(configured = false),
            time = FakeTime(),
            zone = TimeZone.UTC,
        )

        assertNotNull(writer.generate())
        assertNull(writer.generate())
        assertEquals(1, recollections.items.size)
    }
}
