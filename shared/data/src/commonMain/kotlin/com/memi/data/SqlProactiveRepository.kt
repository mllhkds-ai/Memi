package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.repository.ProactiveRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SqlProactiveRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ProactiveRepository {

    override fun observePending(): Flow<List<ProactiveSuggestion>> =
        db.proactiveQueries.pendingSuggestions()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeVisible(): Flow<List<ProactiveSuggestion>> =
        db.proactiveQueries.visibleSuggestions()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun pending(): List<ProactiveSuggestion> = withContext(dispatcher) {
        db.proactiveQueries.pendingSuggestions().executeAsList().map { it.toDomain() }
    }

    override suspend fun visible(): List<ProactiveSuggestion> = withContext(dispatcher) {
        db.proactiveQueries.visibleSuggestions().executeAsList().map { it.toDomain() }
    }

    override suspend fun all(): List<ProactiveSuggestion> = withContext(dispatcher) {
        db.proactiveQueries.allSuggestions().executeAsList().map { it.toDomain() }
    }

    override suspend fun insert(suggestion: ProactiveSuggestion) {
        withContext(dispatcher) {
            db.proactiveQueries.insertSuggestion(
                id = suggestion.id,
                kind = suggestion.kind.name,
                level = suggestion.level.name,
                status = suggestion.status.name,
                title = suggestion.title,
                body = suggestion.body,
                created_at = suggestion.createdAt,
                trigger_at = suggestion.triggerAt,
                event_start_at = suggestion.eventStartAt,
                related_id = suggestion.relatedId,
                dedupe_key = suggestion.dedupeKey,
            )
        }
    }

    override suspend fun existsByDedupeKey(key: String): Boolean = withContext(dispatcher) {
        db.proactiveQueries.suggestionByDedupeKey(key).executeAsOneOrNull() != null
    }

    override suspend fun setStatus(id: String, status: ProactiveStatus) {
        withContext(dispatcher) {
            db.proactiveQueries.updateSuggestionStatus(status.name, id)
        }
    }

    override suspend fun clearAll() {
        withContext(dispatcher) {
            db.proactiveQueries.deleteAllSuggestions()
        }
    }
}
