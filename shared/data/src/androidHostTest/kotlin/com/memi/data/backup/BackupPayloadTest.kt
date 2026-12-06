package com.memi.data.backup

import com.memi.domain.backup.BackupManifest
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Recollection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupPayloadTest {

    @Test
    fun messageRoundTripKeepsBlocksTurnAndBurst() {
        val message = ChatMessage(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            content = "在呢",
            createdAt = 100,
            blocks = listOf(
                MessageBlock.Sticker("hug"),
                MessageBlock.Image("chat_images/a.jpg", 10, 20, "image/jpeg"),
                MessageBlock.Text("在呢"),
            ),
            turnId = "turn-1",
            burstIndex = 2,
        )

        val restored = message.toBackup().toDomain()
        assertNotNull(restored)
        assertEquals(message, restored)
        assertEquals("turn-1", restored.turnId)
        assertEquals(2, restored.burstIndex)
    }

    @Test
    fun oldMessageWithoutTurnIdFallsBackToItsOwnId() {
        val dto = BackupChatMessage(
            id = "m1",
            sessionId = "s1",
            role = "USER",
            content = "hi",
            createdAt = 1,
            status = "SENT",
            turnId = "",
        )
        val restored = dto.toDomain()
        assertNotNull(restored)
        assertEquals("m1", restored.turnId)
    }

    @Test
    fun memoryRoundTripKeepsEveryField() {
        val memory = MemoryItem(
            id = "mem1",
            layer = MemoryLayer.RELATIONSHIP,
            category = MemoryCategory.PREFERENCE,
            content = "用户喜欢冰美式",
            keywords = listOf("咖啡", "偏好"),
            importance = 0.7f,
            emotionalValence = 0.3f,
            createdAt = 10,
            lastAccessedAt = 20,
            accessCount = 3,
            ttlAt = 30,
            status = com.memi.domain.model.MemoryStatus.ACTIVE,
            sessionId = "s1",
        )

        val restored = memory.toBackup().toDomain()
        assertNotNull(restored)
        assertEquals(memory, restored)
    }

    @Test
    fun recollectionRoundTripKeepsHighlights() {
        val recollection = Recollection(
            id = "r1",
            title = "那个下午",
            summary = "聊了很久",
            highlights = listOf("海边", "日落"),
            periodStart = 10,
            periodEnd = 20,
            messageCount = 6,
            createdAt = 30,
        )
        assertEquals(recollection, recollection.toBackup().toDomain())
    }

    @Test
    fun mediaPathNormalizationBlocksEscapesAndUnknownDirs() {
        assertEquals(
            "avatars/a.jpg",
            BackupPayloadCodec.normalizeMediaRelativePath("avatars/a.jpg"),
        )
        assertEquals(
            "chat_images/a.jpg",
            BackupPayloadCodec.normalizeMediaRelativePath("/chat_images/a.jpg"),
        )
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath(null))
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath(""))
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath("../secret"))
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath("avatars/../../secret"))
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath("/data/data/com.memi/x.jpg"))
        assertNull(BackupPayloadCodec.normalizeMediaRelativePath("tts/cache.wav"))
    }

    @Test
    fun referencedMediaSkipsUnsafeImagePaths() {
        val messages = listOf(
            backupMessage(
                "m1",
                listOf(
                    MessageBlock.Image("chat_images/ok.jpg", 1, 1),
                    MessageBlock.Image("../../evil.jpg", 1, 1),
                    MessageBlock.Image("tts/not-an-image.wav", 1, 1),
                    MessageBlock.Sticker("hug"),
                ),
            ),
            backupMessage("m2", listOf(MessageBlock.Text("hi"))),
        )

        val paths = BackupPayloadCodec.collectReferencedMediaPaths(
            avatarImagePath = "avatars/me.png",
            messages = messages,
        )

        assertEquals(listOf("avatars/me.png", "chat_images/ok.jpg"), paths)
    }

    @Test
    fun countsReflectPayloadSizes() {
        val payload = BackupPayload(
            exportedAt = 1L,
            sessions = listOf(BackupChatSession("s1", "t", 1, 2)),
            messages = listOf(backupMessage("m1", emptyList())),
            memories = listOf(
                BackupMemoryItem(
                    id = "m",
                    layer = "EPISODIC",
                    category = "EVENT",
                    content = "x",
                    keywordsJson = "[]",
                    importance = 0.5,
                    emotionalValence = 0.0,
                    createdAt = 1,
                    lastAccessedAt = 1,
                    accessCount = 0,
                    status = "ACTIVE",
                ),
            ),
        )

        val counts = BackupPayloadCodec.buildCounts(payload, mediaCount = 4)
        assertEquals(1, counts.sessions)
        assertEquals(1, counts.messages)
        assertEquals(1, counts.memories)
        assertEquals(4, counts.mediaFiles)
        assertTrue(!counts.isEmpty)
    }

    @Test
    fun manifestRejectsNewerVersionWithReadableMessage() {
        val raw = """{"formatVersion":99,"appVersion":"9","exportedAt":1,"personaName":"米米"}"""
        val result = BackupPayloadCodec.decodeManifest(raw)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull().orEmptyMessage().contains("版本"))
    }

    @Test
    fun manifestAcceptsCurrentVersion() {
        val raw = BackupPayloadCodec.encodeManifest(
            BackupManifest(
                exportedAt = 1L,
                personaName = "米米",
                counts = com.memi.domain.backup.BackupCounts(sessions = 1),
            ),
        )
        val manifest = BackupPayloadCodec.decodeManifest(raw).getOrThrow()
        assertEquals(BackupManifest.CURRENT_FORMAT_VERSION, manifest.formatVersion)
        assertEquals("米米", manifest.personaName)
    }

    @Test
    fun sessionRoundTripKeepsIdentity() {
        val session = ChatSession("s1", "对话", 10, 20, 15)
        assertEquals(session, session.toBackup().toDomain())
    }

    private fun backupMessage(id: String, blocks: List<MessageBlock>): BackupChatMessage =
        BackupChatMessage(
            id = id,
            sessionId = "s1",
            role = "USER",
            content = blocks.filterIsInstance<MessageBlock.Text>().joinToString("") { it.text },
            createdAt = 1,
            status = "SENT",
            blocksJson = com.memi.data.encodeBlocks(blocks),
        )

    private fun Throwable?.orEmptyMessage(): String = this?.message.orEmpty()
}
