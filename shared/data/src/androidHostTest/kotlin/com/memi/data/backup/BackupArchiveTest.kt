package com.memi.data.backup

import com.memi.data.encodeBlocks
import com.memi.domain.backup.BackupManifest
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.Recollection
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupArchiveTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun archiveRoundTripKeepsPayloadAndMedia() {
        val dir = newTempDir()
        val mediaSource = File(dir, "media-source").apply { mkdirs() }
        val avatar = File(mediaSource, "avatar.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val chatImage = File(mediaSource, "chat.jpg").apply { writeBytes(byteArrayOf(4, 5)) }

        val payload = samplePayload()
        val manifest = BackupManifest(
            exportedAt = 1_700_000_000_000,
            personaName = "米米",
            intimacy = 42,
            counts = BackupPayloadCodec.buildCounts(payload, 2),
        )
        val archive = File(dir, "backup.zip")

        BackupArchive.write(
            target = archive,
            manifest = manifest,
            payload = payload,
            media = mapOf(
                "avatars/avatar.jpg" to avatar,
                "chat_images/chat.jpg" to chatImage,
            ),
        ).getOrThrow()

        val restoreDir = File(dir, "restored").apply { mkdirs() }
        BackupArchive.openForRestore(archive).getOrThrow().use { reader ->
            assertEquals(manifest.personaName, reader.manifest.personaName)
            assertEquals(42, reader.manifest.intimacy)
            assertEquals(2, reader.manifest.counts.mediaFiles)
            assertEquals(1, reader.payload.sessions.size)
            assertEquals(1, reader.payload.memories.size)
            assertEquals(2, reader.mediaPaths.size)

            val extracted = reader.extractMedia(restoreDir)
            assertEquals(2, extracted)
            assertContentEquals(
                byteArrayOf(1, 2, 3),
                File(restoreDir, "avatars/avatar.jpg").readBytes(),
            )
            assertContentEquals(
                byteArrayOf(4, 5),
                File(restoreDir, "chat_images/chat.jpg").readBytes(),
            )
        }
    }

    @Test
    fun archiveRejectsMediaPathTraversal() {
        val dir = newTempDir()
        val payload = samplePayload()
        val manifest = BackupManifest(
            exportedAt = 1L,
            personaName = "米米",
            counts = BackupPayloadCodec.buildCounts(payload, mediaCount = 0),
        )
        val archive = File(dir, "evil.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putJson(BackupArchive.MANIFEST_ENTRY, BackupPayloadCodec.encodeManifest(manifest))
            zip.putJson(BackupArchive.PAYLOAD_ENTRY, BackupPayloadCodec.encodePayload(payload))
            zip.putNextEntry(ZipEntry("media/../outside.jpg"))
            zip.write(byteArrayOf(1))
            zip.closeEntry()
        }

        assertFailsWith<IllegalArgumentException> {
            BackupArchive.openForRestore(archive).getOrThrow()
        }
    }

    @Test
    fun archiveRejectsNewerFormatVersion() {
        val dir = newTempDir()
        val payload = samplePayload()
        val future = BackupManifest(
            formatVersion = BackupManifest.CURRENT_FORMAT_VERSION + 1,
            exportedAt = 1L,
            personaName = "米米",
            counts = BackupPayloadCodec.buildCounts(payload, 0),
        )
        val archive = File(dir, "future.zip")
        BackupArchive.write(archive, future, payload, emptyMap()).getOrThrow()

        val error = assertFailsWith<IllegalArgumentException> {
            BackupArchive.openForRestore(archive).getOrThrow()
        }
        assertTrue(error.message.orEmpty().contains("版本"))
    }

    @Test
    fun archiveRequiresManifest() {
        val dir = newTempDir()
        val archive = File(dir, "empty.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putJson(BackupArchive.PAYLOAD_ENTRY, BackupPayloadCodec.encodePayload(samplePayload()))
        }

        val error = assertFailsWith<IllegalArgumentException> {
            BackupArchive.openForRestore(archive).getOrThrow()
        }
        assertTrue(error.message.orEmpty().contains("Memi"))
    }

    private fun samplePayload(): BackupPayload = BackupPayload(
        exportedAt = 1_700_000_000_000,
        personaCore = DefaultPersona.create(),
        personaState = DynamicState(intimacy = 42),
        sessions = listOf(
            BackupChatSession(
                id = "s1",
                title = "和米米的对话",
                createdAt = 10,
                updatedAt = 20,
            ),
        ),
        messages = listOf(
            BackupChatMessage(
                id = "m1",
                sessionId = "s1",
                role = "USER",
                content = "你好",
                createdAt = 11,
                status = "SENT",
                blocksJson = encodeBlocks(listOf(MessageBlock.Text("你好"))),
                turnId = "t1",
                burstIndex = 0,
            ),
            BackupChatMessage(
                id = "m2",
                sessionId = "s1",
                role = "ASSISTANT",
                content = "",
                createdAt = 12,
                status = "SENT",
                blocksJson = encodeBlocks(
                    listOf(MessageBlock.Sticker("hug"), MessageBlock.Text("在呢")),
                ),
                turnId = "t1",
                burstIndex = 1,
            ),
        ),
        memories = listOf(
            BackupMemoryItem(
                id = "mem1",
                layer = "EPISODIC",
                category = "EVENT",
                content = "用户今天去了海边",
                keywordsJson = """["海边","今天"]""",
                importance = 0.7,
                emotionalValence = 0.4,
                createdAt = 13,
                lastAccessedAt = 14,
                accessCount = 2,
                status = "ACTIVE",
            ),
        ),
        intentions = listOf(
            IntentionProfile(
                id = "i1",
                kind = IntentionKind.PREFERENCE,
                subject = "饮品",
                statement = "喜欢冰美式",
                firstSeenAt = 15,
                lastSeenAt = 16,
            ),
        ),
        recollections = listOf(
            BackupRecollection(
                id = "r1",
                title = "一个下午",
                summary = "聊了很久",
                highlightsJson = """["海边"]""",
                periodStart = 10,
                periodEnd = 20,
                messageCount = 2,
                createdAt = 21,
            ),
        ),
        settings = BackupSettings(
            baseUrl = "https://api.deepseek.com",
            model = "deepseek-flash",
            temperature = 0.8f,
            onboardingCompleted = true,
        ),
    )

    /** 测试里只需要一个与 payload 对得上的计数。 */
    private fun newTempDir(): File =
        Files.createTempDirectory("memi-backup-test").toFile().also { tempDirs += it }

    private fun ZipOutputStream.putJson(entry: String, content: String) {
        putNextEntry(ZipEntry(entry))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun assertContentEquals(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.toList(), actual.toList())
    }
}
