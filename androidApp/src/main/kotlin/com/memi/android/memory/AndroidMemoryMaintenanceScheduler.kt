package com.memi.android.memory

import com.memi.agent.memory.MemoryMaintenance
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.memory.MemoryMaintenanceScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 把「整理记忆」挪到用户看不见的时间点。
 *
 * 三个触发口：
 * 1. 聊完一轮之后的静默期——每次新消息都把计时推后，用户还在聊就绝不动手；
 * 2. 退出对话/应用退到后台——用 [flush] 立刻补一次，别等到下次打开；
 * 3. 冷启动——上一进程可能被杀在整理之前，启动时把欠的补上。
 *
 * 整条链路没有任何 UI 提示：用户看到的只是「过了几天，她居然还记得」。
 */
class AndroidMemoryMaintenanceScheduler(
    private val scope: CoroutineScope,
    private val maintenance: MemoryMaintenance,
) : MemoryMaintenanceScheduler {

    private val gate = Mutex()
    private var pending: Job? = null

    @Volatile
    private var lastSessionId: String? = null

    override fun nudge(sessionId: String) {
        lastSessionId = sessionId
        pending?.cancel()
        pending = scope.launch {
            delay(QUIET_WINDOW_MS)
            gate.withLock {
                runCatching { maintenance.run(sessionId) }
                    .onFailure { Diagnostics.error("maintenance.nudge.failed", it) }
            }
        }
    }

    override fun flush() {
        val sessionId = lastSessionId
        pending?.cancel()
        pending = scope.launch {
            gate.withLock {
                runCatching { maintenance.run(sessionId) }
                    .onFailure { Diagnostics.error("maintenance.flush.failed", it) }
            }
        }
    }

    /** 冷启动补跑：上一个进程可能在被杀之前没来得及整理。 */
    fun catchUp() {
        pending?.cancel()
        pending = scope.launch {
            gate.withLock {
                runCatching { maintenance.run() }
                    .onFailure { Diagnostics.error("maintenance.catchup.failed", it) }
            }
        }
    }

    private companion object {
        /** 停手一分多钟还没再开口，就认为这一轮聊完了。 */
        const val QUIET_WINDOW_MS = 75_000L
    }
}
