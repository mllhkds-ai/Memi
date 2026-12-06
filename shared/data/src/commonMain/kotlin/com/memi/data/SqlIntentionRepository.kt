package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.repository.IntentionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class SqlIntentionRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IntentionRepository {

    override fun observeAll(): Flow<List<IntentionProfile>> =
        db.intentionQueries.allIntentions()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun all(): List<IntentionProfile> = withContext(dispatcher) {
        db.intentionQueries.allIntentions().executeAsList().map { it.toDomain() }
    }

    override suspend fun bySubject(subject: String): IntentionProfile? = withContext(dispatcher) {
        db.intentionQueries.intentionBySubject(subject).executeAsOneOrNull()?.toDomain()
    }

    override suspend fun upsert(profile: IntentionProfile) {
        withContext(dispatcher) {
            db.intentionQueries.insertIntention(
                id = profile.id,
                kind = profile.kind.name,
                subject = profile.subject,
                statement = profile.statement,
                contexts = json.encodeToString(profile.contexts),
                confidence = profile.confidence.toDouble(),
                evidence_count = profile.evidenceCount.toLong(),
                first_seen_at = profile.firstSeenAt,
                last_seen_at = profile.lastSeenAt,
                last_verified_at = profile.lastVerifiedAt,
                status = profile.status.name,
                source_session_id = profile.sourceSessionId,
                superseded_by = profile.supersededBy,
            )
        }
    }

    override suspend fun updateStatus(id: String, status: IntentionStatus) {
        withContext(dispatcher) {
            db.intentionQueries.updateIntentionStatus(status.name, id)
        }
    }

    override suspend fun clearAll() {
        withContext(dispatcher) {
            db.intentionQueries.deleteAllIntentions()
        }
    }
}
