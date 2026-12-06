package com.memi.debugbridge

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 一个长任务的事件缓冲。
 *
 * 不用 Flow/Channel 是为了让 HTTP 长轮询足够简单：请求线程阻塞在对象锁上，
 * 有新事件或任务结束时立刻返回；请求断开也不会影响任务本身。
 */
internal class DebugJob(
    val id: String,
    val command: String,
    val createdAt: Long = System.currentTimeMillis(),
) {
    private val lock = Object()
    private val events = mutableListOf<JsonObject>()

    @Volatile
    private var status: String = STATUS_RUNNING

    @Volatile
    private var result: JsonObject? = null

    @Volatile
    private var error: JsonObject? = null

    @Volatile
    private var truncated: Boolean = false

    @Volatile
    private var cancelAction: (() -> Unit)? = null

    val isRunning: Boolean
        get() = status == STATUS_RUNNING

    val currentStatus: String
        get() = status

    fun attachCancel(action: () -> Unit) {
        cancelAction = action
    }

    fun append(type: String, fields: JsonObject, offsetMs: Long) {
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) {
                truncated = true
                return
            }
            val seq = events.size
            events += buildJsonObject {
                put("seq", seq)
                put("type", type)
                put("offsetMs", offsetMs.coerceAtLeast(0L))
                fields.entries.forEach { (key, value) -> put(key, value) }
            }
            lock.notifyAll()
        }
    }

    fun complete(result: JsonObject) {
        finish(STATUS_DONE, result, null)
    }

    fun fail(error: JsonObject) {
        finish(STATUS_FAILED, null, error)
    }

    fun cancelled() {
        finish(STATUS_CANCELLED, null, null)
    }

    fun requestCancel() {
        val action = cancelAction
        if (action != null) {
            action()
        } else {
            cancelled()
        }
    }

    fun snapshot(afterSeq: Int, waitMs: Long): JsonObject {
        val safeAfter = afterSeq.coerceAtLeast(0)
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + waitMs.coerceIn(0L, MAX_WAIT_MS)
            while (
                events.size <= safeAfter &&
                status == STATUS_RUNNING &&
                System.currentTimeMillis() < deadline
            ) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            return buildJsonObject {
                put("jobId", id)
                put("command", command)
                put("status", status)
                put("truncated", truncated)
                putJsonArray("events") {
                    events.drop(safeAfter).forEach { add(it) }
                }
                result?.let { put("result", it) }
                error?.let { put("error", it) }
            }
        }
    }

    private fun finish(status: String, result: JsonObject?, error: JsonObject?) {
        synchronized(lock) {
            this.status = status
            this.result = result
            this.error = error
            lock.notifyAll()
        }
    }

    private companion object {
        const val MAX_EVENTS = 5_000
        const val MAX_WAIT_MS = 25_000L
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_DONE = "DONE"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELLED = "CANCELLED"
    }
}

internal class DebugJobRegistry {
    private val counter = AtomicLong(0)
    private val jobs = ConcurrentHashMap<String, DebugJob>()

    fun create(command: String): DebugJob {
        val job = DebugJob(
            id = "job-${System.currentTimeMillis().toString(36)}-${counter.incrementAndGet()}",
            command = command,
        )
        jobs[job.id] = job
        prune()
        return job
    }

    fun get(id: String): DebugJob? = jobs[id]

    fun list(): List<DebugJob> = jobs.values.sortedByDescending { it.createdAt }

    fun cancel(id: String): Boolean {
        val job = jobs[id] ?: return false
        job.requestCancel()
        return true
    }

    private fun prune() {
        if (jobs.size <= MAX_JOBS) return
        jobs.values
            .filterNot { it.isRunning }
            .sortedBy { it.createdAt }
            .take(jobs.size - MAX_JOBS)
            .forEach { jobs.remove(it.id) }
    }

    private companion object {
        const val MAX_JOBS = 20
    }
}
