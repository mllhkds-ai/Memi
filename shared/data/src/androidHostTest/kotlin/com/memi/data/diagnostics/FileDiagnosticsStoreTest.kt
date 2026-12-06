package com.memi.data.diagnostics

import com.memi.domain.diagnostics.DiagnosticEntry
import com.memi.domain.diagnostics.DiagnosticLevel
import com.memi.domain.diagnostics.Diagnostics
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FileDiagnosticsStoreTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        Diagnostics.resetForTest()
        tempDirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun persistsRedactsAndReloadsCrash() = runTest {
        val dir = newTempDir()
        val store = FileDiagnosticsStore(dir, maxMemoryEntries = 32)
        Diagnostics.install(store)
        Diagnostics.info(
            "test.event",
            mapOf(
                "model" to "deepseek-flash",
                "apiKey" to "sk-should-never-appear",
                "prompt" to "用户原文",
                "promptChars" to "123",
            ),
        )
        Diagnostics.crash(IllegalStateException("boom"), mapOf("thread" to "main"))

        store.loadPersisted()
        val entries = store.entries.value
        assertEquals(2, entries.size)
        val info = entries.first { it.event == "test.event" }
        assertEquals("deepseek-flash", info.attributes["model"])
        assertEquals("***", info.attributes["apiKey"])
        assertEquals("***", info.attributes["prompt"])
        assertEquals("123", info.attributes["promptChars"])
        assertEquals("app.crash", store.crash.value?.event)

        val exported = store.exportJsonl()
        assertTrue(exported.contains("test.event"))
        assertTrue(exported.contains("app.crash"))
        assertTrue(!exported.contains("sk-should-never-appear"))
        assertTrue(!exported.contains("用户原文"))

        store.consumeCrash()
        assertNull(store.crash.value)

        val reloaded = FileDiagnosticsStore(dir)
        reloaded.loadPersisted()
        assertEquals(2, reloaded.entries.value.size)
        assertNull(reloaded.crash.value)
    }

    @Test
    fun rotatesBoundedFilesWithoutCrashing() = runTest {
        val dir = newTempDir()
        val store = FileDiagnosticsStore(
            root = dir,
            maxFileBytes = 240,
            maxFiles = 2,
            maxMemoryEntries = 100,
        )
        repeat(24) { index ->
            store.append(
                DiagnosticEntry(
                    id = "id-$index",
                    timestamp = index.toLong(),
                    level = DiagnosticLevel.INFO,
                    event = "event.$index",
                    attributes = mapOf("payload" to "x".repeat(80)),
                ),
            )
        }

        val files = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".log") }
        assertTrue(files.size <= 2, "轮转后最多保留 2 个日志文件，实际 ${files.size}")
        store.loadPersisted()
        assertTrue(store.entries.value.isNotEmpty())
        assertTrue(store.entries.value.size <= 100)
    }

    private fun newTempDir(): File =
        Files.createTempDirectory("memi-diagnostics-test").toFile().also { tempDirs += it }
}
