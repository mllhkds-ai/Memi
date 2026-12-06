package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.Recollection
import com.memi.domain.repository.RecollectionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class SqlRecollectionRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : RecollectionRepository {

    override fun observeAll(): Flow<List<Recollection>> =
        db.recollectionQueries.allRecollections()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun all(): List<Recollection> = withContext(dispatcher) {
        db.recollectionQueries.allRecollections().executeAsList().map { it.toDomain() }
    }

    override suspend fun insert(recollection: Recollection) = withContext(dispatcher) {
        db.recollectionQueries.insertRecollection(
            id = recollection.id,
            title = recollection.title,
            summary = recollection.summary,
            highlights = json.encodeToString(recollection.highlights),
            period_start = recollection.periodStart,
            period_end = recollection.periodEnd,
            message_count = recollection.messageCount.toLong(),
            created_at = recollection.createdAt,
        )
        Unit
    }

    override suspend fun latestPeriodEnd(): Long? = withContext(dispatcher) {
        db.recollectionQueries.latestPeriodEnd()
            .executeAsOneOrNull()
            ?.MAX
            ?.takeIf { it > 0L }
    }

    override suspend fun clearAll() = withContext(dispatcher) {
        db.recollectionQueries.deleteAllRecollections()
        Unit
    }
}
