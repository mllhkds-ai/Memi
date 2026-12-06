package com.memi.debugbridge

import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class MockModelTest {

    @Test
    fun `chat queue is consumed in order`() {
        val controller = MockModelController()
        controller.load(
            buildJsonObject {
                put("enabled", true)
                putJsonObject("queues") {
                    putJsonArray("chat") {
                        addJsonObject { put("text", "hello") }
                        addJsonObject { put("chunks", kotlinx.serialization.json.buildJsonArray {
                            add(JsonPrimitive("a"))
                            add(JsonPrimitive("b"))
                        }) }
                    }
                }
            },
        )
        val prompt = LlmPrompt(
            system = "system",
            messages = listOf(LlmMessage(role = "user", content = "hi")),
            label = "chat",
        )
        assertEquals(listOf("hello"), controller.next(prompt, 0.8f)?.chunks)
        assertEquals(listOf("a", "b"), controller.next(prompt, 0.8f)?.chunks)
        assertNull(controller.next(prompt, 0.8f))
        assertEquals(1, controller.stateJson()["misses"]?.let { (it as JsonPrimitive).content.toInt() })
    }

    @Test
    fun `route has builtin low confidence response`() {
        val controller = MockModelController()
        controller.load(buildJsonObject { put("enabled", true) })
        val prompt = LlmPrompt(
            system = "system",
            messages = emptyList(),
            label = "route",
        )
        val response = controller.next(prompt, 0f)
        assertTrue(response?.chunks?.first()?.contains("\"confidence\":0.0") == true)
        assertEquals(0, controller.stateJson()["misses"]?.let { (it as JsonPrimitive).content.toInt() })
    }

    @Test
    fun `chat message serializes blocks for data dump`() {
        val message = ChatMessage(
            id = "m-1",
            sessionId = "s-1",
            role = MessageRole.ASSISTANT,
            content = "你好",
            createdAt = 1_700_000_000_000L,
            blocks = listOf(
                MessageBlock.Text("你好"),
                MessageBlock.Sticker("wave"),
            ),
            turnId = "turn-1",
            burstIndex = 2,
        )
        val json = debugJson.encodeToJsonElement(ChatMessage.serializer(), message)
        assertTrue(json.toString().contains("\"text\":\"你好\""))
        assertTrue(json.toString().contains("\"burstIndex\":2"))
        val session = ChatSession("s-1", "标题", 1L, 2L)
        assertTrue(
            debugJson.encodeToJsonElement(ChatSession.serializer(), session)
                .toString()
                .contains("\"title\":\"标题\""),
        )
    }
}
