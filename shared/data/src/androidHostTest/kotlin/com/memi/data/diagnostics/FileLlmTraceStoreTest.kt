package com.memi.data.diagnostics

import com.memi.domain.diagnostics.LlmTurnTrace
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FileLlmTraceStoreTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun keepsNewestTracesAndReloadsFromDisk() = runTest {
        val dir = newTempDir()
        val store = FileLlmTraceStore(dir, maxTraces = 2)
        store.record(trace("trace-1", 1))
        store.record(trace("trace-2", 2))
        store.record(trace("trace-3", 3))

        assertEquals(listOf("trace-3", "trace-2"), store.traces.value.map { it.id })
        val exported = store.exportJsonl()
        assertTrue(exported.contains("trace-3"))
        assertTrue(exported.contains("prompt for trace-3"))

        val reloaded = FileLlmTraceStore(dir, maxTraces = 2)
        reloaded.loadPersisted()
        assertEquals(listOf("trace-3", "trace-2"), reloaded.traces.value.map { it.id })
        assertEquals("response for trace-3", reloaded.traces.value.first().rawOutput)

        reloaded.clear()
        assertTrue(reloaded.traces.value.isEmpty())
    }

    private fun trace(id: String, createdAt: Long): LlmTurnTrace = LlmTurnTrace(
        id = id,
        createdAt = createdAt,
        traceId = "turn-$id",
        sessionId = "session-1",
        label = "chat",
        model = "deepseek-flash",
        temperature = 0.8f,
        system = "system for $id",
        messages = listOf(
            com.memi.domain.diagnostics.LlmTraceMessage(
                role = "user",
                content = "prompt for $id",
                imageCount = 1,
            ),
        ),
        promptChars = 10,
        rawOutput = "response for $id",
        ttftMs = 120,
        totalMs = 800,
    )

    private fun newTempDir(): File =
        Files.createTempDirectory("memi-llm-trace-test").toFile().also { tempDirs += it }
}
