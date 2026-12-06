package com.memi.domain

import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardField
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.tool.CalendarEventDraft
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatMessageBlocksTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun legacyMessageFallsBackToSingleTextBlock() {
        val message = ChatMessage(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.USER,
            content = "今天有点累",
            createdAt = 1L,
        )

        assertEquals(listOf(MessageBlock.Text("今天有点累")), MessageProjection.blocks(message))
        assertEquals("今天有点累", MessageProjection.transcript(message))
        assertTrue(MessageProjection.isSpeakable(message))
    }

    @Test
    fun textFactoryKeepsContentAndBlocksInSync() {
        val message = ChatMessages.text(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            text = "那就先歇会儿。",
            createdAt = 1L,
        )

        assertEquals("那就先歇会儿。", message.content)
        assertEquals("那就先歇会儿。", MessageProjection.text(message))
    }

    @Test
    fun imageOnlyMessageHasNoTextButProjectsToPlaceholder() {
        val message = ChatMessages.image(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.USER,
            image = MessageBlock.Image(path = "chat/a.jpg", width = 1080, height = 1440),
            createdAt = 1L,
        )

        assertEquals("", message.content)
        assertEquals("", MessageProjection.text(message))
        assertEquals(MessageProjection.IMAGE_PLACEHOLDER, MessageProjection.transcript(message))
        assertFalse(MessageProjection.isSpeakable(message))
        assertFalse(MessageProjection.isMemoryCandidate(message))
    }

    @Test
    fun imageWithCaptionKeepsCaptionAsContent() {
        val message = ChatMessages.image(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.USER,
            image = MessageBlock.Image(path = "chat/a.jpg", width = 1080, height = 1440),
            createdAt = 1L,
            caption = "  海边  ",
        )

        assertEquals("海边", message.content)
        assertEquals("[图片]海边", MessageProjection.transcript(message))
        assertTrue(MessageProjection.isSpeakable(message))
    }

    @Test
    fun stickerIsNeitherSpeakableNorMemorableButStaysInTranscript() {
        val message = ChatMessages.sticker(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            stickerId = "hug",
            createdAt = 1L,
        )

        assertEquals("", message.content)
        // 贴纸要进转写：模型看不见自己发过什么，就会一轮接一轮重复同一张。
        assertEquals("[贴纸:抱抱]", MessageProjection.transcript(message))
        assertFalse(MessageProjection.isSpeakable(message))
        assertFalse(MessageProjection.isMemoryCandidate(message))
    }

    @Test
    fun unknownStickerIdDegradesToAGenericLabel() {
        // 编出来的 id 不能回灌给模型，否则它会以为自己发过一张不存在的贴纸。
        val message = ChatMessages.sticker(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            stickerId = "一只开心的猫猫",
            createdAt = 1L,
        )

        assertEquals("[贴纸:贴纸]", MessageProjection.transcript(message))
    }

    @Test
    fun cardIsNeitherSpeakableNorInTranscript() {
        val message = ChatMessages.card(
            id = "m1",
            sessionId = "s1",
            payload = ActionCardPayload(
                kind = ActionCardKind.TIMER,
                state = ActionCardState.SUCCESS,
                title = "我盯着时间，到点叫你",
                fields = listOf(CardField("时长", "25 分钟")),
            ),
            createdAt = 1L,
        )

        assertEquals("", message.content)
        assertEquals("", MessageProjection.transcript(message))
        assertFalse(MessageProjection.isSpeakable(message))
    }

    @Test
    fun burstMessagesShareTurnAndKeepOrder() {
        val turn = "turn-1"
        val first = ChatMessages.text("m1", "s1", MessageRole.ASSISTANT, "真的吗", 1L, turnId = turn, burstIndex = 0)
        val second = ChatMessages.text("m2", "s1", MessageRole.ASSISTANT, "快讲讲", 2L, turnId = turn, burstIndex = 1)

        assertEquals(turn, first.turnId)
        assertEquals(turn, second.turnId)
        assertEquals(0, first.burstIndex)
        assertEquals(1, second.burstIndex)
    }

    @Test
    fun blocksRoundTripThroughJson() {
        val blocks: List<MessageBlock> = listOf(
            MessageBlock.Text("看这个"),
            MessageBlock.Image(path = "chat/a.jpg", width = 1080, height = 1440),
            MessageBlock.Sticker("see"),
            MessageBlock.ActionCard(
                ActionCardPayload(
                    kind = ActionCardKind.CALENDAR_WRITE,
                    state = ActionCardState.SUCCESS,
                    title = "写进日历了",
                    fields = listOf(CardField("时间", "周五 15:00")),
                    refId = "42",
                    draft = CalendarEventDraft(
                        title = "牙医",
                        startMillis = 1L,
                        endMillis = 2L,
                        timezone = "Asia/Shanghai",
                    ),
                ),
            ),
        )

        val encoded = json.encodeToString(blocks)
        val decoded = json.decodeFromString<List<MessageBlock>>(encoded)

        assertEquals(blocks, decoded)
    }

    @Test
    fun lastTurnsCountsBubblesAsOneTurn() {
        val messages = buildList {
            repeat(3) { turn ->
                add(userMessage("u$turn", "turn$turn"))
                // 每轮两条气泡：按消息条数切会把轮次算成两倍。
                add(assistantMessage("a${turn}_0", "turn$turn", burstIndex = 0))
                add(assistantMessage("a${turn}_1", "turn$turn", burstIndex = 1))
            }
        }

        val kept = MessageProjection.lastTurns(messages, 2)

        assertEquals(6, kept.size)
        assertEquals("turn1", kept.first().turnId)
        assertEquals("turn2", kept.last().turnId)
    }

    @Test
    fun lastTurnsKeepsEverythingWhenUnderBudget() {
        val messages = listOf(
            userMessage("u0", "turn0"),
            assistantMessage("a0", "turn0", burstIndex = 0),
        )

        assertEquals(messages, MessageProjection.lastTurns(messages, 8))
        assertTrue(MessageProjection.lastTurns(messages, 0).isEmpty())
    }

    private fun userMessage(id: String, turnId: String): ChatMessage = ChatMessages.text(
        id = id,
        sessionId = "s",
        role = MessageRole.USER,
        text = "第 $id 句",
        createdAt = 1L,
        turnId = turnId,
    )

    private fun assistantMessage(id: String, turnId: String, burstIndex: Int): ChatMessage = ChatMessages.text(
        id = id,
        sessionId = "s",
        role = MessageRole.ASSISTANT,
        text = "第 $id 句",
        createdAt = 2L,
        turnId = turnId,
        burstIndex = burstIndex,
    )
}
