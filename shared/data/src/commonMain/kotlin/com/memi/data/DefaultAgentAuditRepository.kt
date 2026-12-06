package com.memi.data

import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.repository.AgentAuditRepository
import com.memi.platform.KeyValueStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 审计日志量小、只用于治理，保存在本地 KV 中，最多保留最近 100 条。
 * 不保存用户原文和日程内容。
 */
class DefaultAgentAuditRepository(
    private val keyValueStore: KeyValueStore,
) : AgentAuditRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val _entries = MutableStateFlow(load())

    override fun observeRecent(limit: Int): Flow<List<AgentAuditEntry>> =
        _entries.map { entries -> entries.take(limit) }

    override suspend fun record(entry: AgentAuditEntry) {
        mutex.withLock {
            val next = (listOf(entry) + _entries.value)
                .sortedByDescending { it.createdAt }
                .take(MAX_ENTRIES)
            _entries.value = next
            persist(next)
        }
    }

    override suspend fun clear() {
        mutex.withLock {
            _entries.value = emptyList()
            keyValueStore.remove(KEY_AUDIT)
        }
    }

    override suspend fun replaceAll(entries: List<AgentAuditEntry>) {
        mutex.withLock {
            val next = entries
                .sortedByDescending { it.createdAt }
                .take(MAX_ENTRIES)
            _entries.value = next
            if (next.isEmpty()) {
                keyValueStore.remove(KEY_AUDIT)
            } else {
                persist(next)
            }
        }
    }

    private fun load(): List<AgentAuditEntry> {
        val raw = keyValueStore.getString(KEY_AUDIT) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<AgentAuditEntry>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun persist(entries: List<AgentAuditEntry>) {
        runCatching {
            keyValueStore.putString(KEY_AUDIT, json.encodeToString(entries))
        }
    }

    private companion object {
        const val KEY_AUDIT = "agent.audit"
        const val MAX_ENTRIES = 100
    }
}
