package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.EmbeddingModel
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.embeddingText
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class SqlMemoryRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val embeddingModel: EmbeddingModel? = null,
    private val vectorIndex: MemoryVectorIndex? = null,
) : MemoryRepository {

    override fun observeAll(): Flow<List<MemoryItem>> =
        db.memoryQueries.allMemories()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun candidates(now: Long, limit: Int): List<MemoryItem> =
        withContext(dispatcher) {
            db.memoryQueries.candidateMemories(now, limit.toLong())
                .executeAsList()
                .map { it.toDomain() }
        }

    override suspend fun all(): List<MemoryItem> = withContext(dispatcher) {
        db.memoryQueries.allMemories().executeAsList().map { it.toDomain() }
    }

    override suspend fun forMaintenance(now: Long): List<MemoryItem> = withContext(dispatcher) {
        // 衰减要看「已经淡出的」，清理要看「淡出很久的」，所以两张都要。
        db.memoryQueries.activeMemories().executeAsList().map { it.toDomain() } +
            db.memoryQueries.fadedMemoriesBefore(now).executeAsList().map { it.toDomain() }
    }

    override suspend fun byIds(ids: Set<String>): List<MemoryItem> {
        if (ids.isEmpty()) return emptyList()
        return withContext(dispatcher) {
            db.memoryQueries.memoriesByIds(ids.toList()).executeAsList().map { it.toDomain() }
        }
    }

    override suspend fun digestForSession(sessionId: String): MemoryItem? =
        withContext(dispatcher) {
            db.memoryQueries.digestForSession(sessionId).executeAsOneOrNull()?.toDomain()
        }

    override suspend fun insert(item: MemoryItem) {
        withContext(dispatcher) {
            db.memoryQueries.insertMemory(
                id = item.id,
                layer = item.layer.name,
                category = item.category.name,
                content = item.content,
                keywords = json.encodeToString(item.keywords),
                importance = item.importance.toDouble(),
                emotional_valence = item.emotionalValence.toDouble(),
                created_at = item.createdAt,
                last_accessed_at = item.lastAccessedAt,
                access_count = item.accessCount.toLong(),
                ttl_at = item.ttlAt,
                status = item.status.name,
                session_id = item.sessionId,
                evidence_count = item.evidenceCount.toLong(),
                last_seen_at = item.lastSeenAt,
            )
        }
        indexVector(item)
    }

    override suspend fun update(item: MemoryItem) {
        withContext(dispatcher) {
            db.memoryQueries.updateMemory(
                content = item.content,
                keywords = json.encodeToString(item.keywords),
                importance = item.importance.toDouble(),
                emotional_valence = item.emotionalValence.toDouble(),
                evidence_count = item.evidenceCount.toLong(),
                last_seen_at = item.lastSeenAt,
                ttl_at = item.ttlAt,
                status = item.status.name,
                layer = item.layer.name,
                category = item.category.name,
                id = item.id,
            )
        }
        // 正文可能变了（合并/改写），向量要跟着重建，否则召回还停在旧语义上。
        indexVector(item)
    }

    override suspend fun updateLifecycle(id: String, importance: Float, status: MemoryStatus) {
        withContext(dispatcher) { db.memoryQueries.updateMemoryLifecycle(importance.toDouble(), status.name, id) }
    }

    override suspend fun maintenanceMark(key: String): Long? = withContext(dispatcher) {
        db.memoryQueries.selectMaintenanceMark(key).executeAsOneOrNull()
    }

    override suspend fun setMaintenanceMark(key: String, value: Long) {
        withContext(dispatcher) { db.memoryQueries.upsertMaintenanceMark(key, value) }
    }

    private suspend fun indexVector(item: MemoryItem) {
        if (item.status != MemoryStatus.ACTIVE) {
            runCatching { vectorIndex?.remove(item.id) }
            return
        }
        val model = embeddingModel ?: return
        val index = vectorIndex ?: return
        val vector = runCatching { model.embed(item.embeddingText()) }.getOrNull() ?: return
        runCatching { index.upsert(item.id, vector) }
    }

    override suspend fun touch(ids: List<String>, now: Long) = withContext(dispatcher) {
        if (ids.isEmpty()) return@withContext
        db.transaction {
            ids.forEach { id -> db.memoryQueries.touchMemory(now, id) }
        }
    }

    override suspend fun delete(id: String) {
        withContext(dispatcher) { db.memoryQueries.deleteMemory(id) }
        runCatching { vectorIndex?.remove(id) }
    }

    override suspend fun deleteMany(ids: List<String>) {
        if (ids.isEmpty()) return
        withContext(dispatcher) {
            db.transaction {
                ids.chunked(SQLITE_IN_LIMIT).forEach { chunk ->
                    db.memoryQueries.deleteMemories(chunk)
                }
            }
        }
        ids.forEach { id -> runCatching { vectorIndex?.remove(id) } }
    }

    override suspend fun clearAll() {
        withContext(dispatcher) { db.memoryQueries.deleteAllMemories() }
        runCatching { vectorIndex?.clear() }
    }

    private companion object {
        /** SQLite 单条语句的绑定变量上限 999；留出余量按 500 分批。 */
        const val SQLITE_IN_LIMIT = 500
    }
}
