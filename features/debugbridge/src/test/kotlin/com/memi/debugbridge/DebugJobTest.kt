package com.memi.debugbridge

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DebugJobTest {

    @Test
    fun `snapshot returns buffered events and running status`() {
        val job = DebugJob("job-test", "chat.send")
        job.append(
            type = "delta",
            fields = buildJsonObject { put("text", "hello") },
            offsetMs = 12,
        )
        val snapshot = job.snapshot(afterSeq = 0, waitMs = 0)
        assertEquals("RUNNING", (snapshot["status"] as JsonPrimitive).content)
        val events = snapshot["events"] as kotlinx.serialization.json.JsonArray
        assertEquals(1, events.size)
        assertTrue(events[0].toString().contains("\"text\":\"hello\""))
    }

    @Test
    fun `snapshot waits for a late event`() {
        val job = DebugJob("job-wait", "chat.send")
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<kotlinx.serialization.json.JsonObject> {
                job.snapshot(afterSeq = 0, waitMs = 2_000)
            }
            Thread.sleep(100)
            job.append(
                type = "turn_started",
                fields = buildJsonObject { put("turnId", "turn-1") },
                offsetMs = 100,
            )
            val snapshot = future.get(3, TimeUnit.SECONDS)
            val events = snapshot["events"] as kotlinx.serialization.json.JsonArray
            assertEquals(1, events.size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `completed job is visible without waiting`() {
        val job = DebugJob("job-done", "chat.consolidate")
        job.complete(buildJsonObject { put("ok", true) })
        val snapshot = job.snapshot(afterSeq = 0, waitMs = 5_000)
        assertEquals("DONE", (snapshot["status"] as JsonPrimitive).content)
        assertTrue(snapshot.toString().contains("\"ok\":true"))
    }
}
