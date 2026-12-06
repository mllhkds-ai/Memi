package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalStatus
import com.memi.domain.repository.GoalRepository
import com.memi.domain.text.TextSignals
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SqlGoalRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : GoalRepository {

    override fun observeOpen(): Flow<List<Goal>> =
        db.goalQueries.openGoals()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun all(): List<Goal> = withContext(dispatcher) {
        db.goalQueries.allGoals().executeAsList().map { it.toDomain() }
    }

    override suspend fun open(): List<Goal> = withContext(dispatcher) {
        db.goalQueries.openGoals().executeAsList().map { it.toDomain() }
    }

    override suspend fun byId(id: String): Goal? = withContext(dispatcher) {
        db.goalQueries.goalById(id).executeAsOneOrNull()?.toDomain()
    }

    override suspend fun insert(goal: Goal) {
        withContext(dispatcher) {
            db.goalQueries.insertGoal(
                id = goal.id,
                title = goal.title,
                source = goal.source.name,
                status = goal.status.name,
                created_at = goal.createdAt,
                due_at = goal.dueAt,
                completed_at = goal.completedAt,
                note = goal.note,
                session_id = goal.sessionId,
                original_text = goal.originalText,
            )
        }
    }

    override suspend fun findOpenByTitle(title: String): Goal? {
        val normalized = TextSignals.normalize(title)
        return open().firstOrNull { goal ->
            TextSignals.similarity(TextSignals.normalize(goal.title), normalized) >= DEDUP_THRESHOLD ||
                TextSignals.normalize(goal.title).contains(normalized) ||
                normalized.contains(TextSignals.normalize(goal.title))
        }
    }

    override suspend fun setStatus(id: String, status: GoalStatus, completedAt: Long?) {
        withContext(dispatcher) {
            db.goalQueries.updateGoalStatus(status.name, completedAt, id)
        }
    }

    override suspend fun clearAll() {
        withContext(dispatcher) {
            db.goalQueries.deleteAllGoals()
        }
    }

    private companion object {
        const val DEDUP_THRESHOLD = 0.6f
    }
}
