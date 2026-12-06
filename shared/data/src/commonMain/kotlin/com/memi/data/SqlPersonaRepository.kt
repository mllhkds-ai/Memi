package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.memi.data.db.MemiDatabase
import com.memi.data.db.Persona_core
import com.memi.data.db.Persona_growth
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.PersonaGrowthRecord
import com.memi.domain.model.PersonaMigration
import com.memi.domain.repository.PersonaRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class SqlPersonaRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PersonaRepository {

    override fun observeCore(): Flow<PersonaCore> =
        db.personaQueries.selectCore(DEFAULT_ID)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { row -> row.decodeCore() ?: DefaultPersona.create() }

    override fun observeState(): Flow<DynamicState> =
        db.personaQueries.selectState(DEFAULT_ID)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { row -> row?.let { decodeState(it.payload) } ?: DynamicState() }

    override fun observeGrowth(): Flow<PersonaGrowth> =
        db.personaQueries.selectGrowth(DEFAULT_ID)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { row -> row.decodeGrowth() ?: PersonaGrowth.default() }

    override fun observeGrowthHistory(limit: Int): Flow<List<PersonaGrowthRecord>> =
        db.personaQueries.growthHistory(limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.mapNotNull { it.toRecord() } }

    override suspend fun core(): PersonaCore = withContext(dispatcher) {
        val row = db.personaQueries.selectCore(DEFAULT_ID).executeAsOneOrNull()
        row.decodeCore() ?: DefaultPersona.create().also { seeded ->
            db.personaQueries.upsertCore(
                id = DEFAULT_ID,
                payload = json.encodeToString(PersonaCore.serializer(), seeded),
                version = seeded.version.toLong(),
            )
        }
    }

    override suspend fun state(): DynamicState = withContext(dispatcher) {
        val row = db.personaQueries.selectState(DEFAULT_ID).executeAsOneOrNull()
        row?.let { decodeState(it.payload) } ?: DynamicState()
    }

    override suspend fun growth(): PersonaGrowth = withContext(dispatcher) {
        db.personaQueries.selectGrowth(DEFAULT_ID).executeAsOneOrNull()?.decodeGrowth()
            ?: PersonaGrowth.default()
    }

    override suspend fun growthHistory(limit: Int): List<PersonaGrowthRecord> =
        withContext(dispatcher) {
            db.personaQueries.growthHistory(limit.toLong()).executeAsList().mapNotNull { it.toRecord() }
        }

    override suspend fun saveState(state: DynamicState) {
        withContext(dispatcher) {
            db.personaQueries.upsertState(
                id = DEFAULT_ID,
                payload = json.encodeToString(DynamicState.serializer(), state),
            )
        }
    }

    override suspend fun saveCore(core: PersonaCore) {
        withContext(dispatcher) {
            // 只维护单一人格；即使调用方带了别的 id，也统一落到 default 这一行。
            val stored = core.copy(id = DEFAULT_ID)
            db.personaQueries.upsertCore(
                id = DEFAULT_ID,
                payload = json.encodeToString(PersonaCore.serializer(), stored),
                version = stored.version.toLong(),
            )
        }
    }

    override suspend fun saveGrowth(growth: PersonaGrowth, reason: String, recordHistory: Boolean) {
        withContext(dispatcher) {
            db.transaction {
                db.personaQueries.upsertGrowth(
                    id = DEFAULT_ID,
                    payload = json.encodeToString(PersonaGrowth.serializer(), growth),
                    version = growth.version.toLong(),
                )
                if (!recordHistory) return@transaction
                // 每次长大顺带留一档，页面上的「她这阵子」直接读这张表。
                db.personaQueries.insertGrowthHistory(
                    version = growth.version.toLong(),
                    payload = json.encodeToString(PersonaGrowth.serializer(), growth),
                    reason = reason.ifBlank { "又熟了一点" },
                    created_at = growth.updatedAt,
                )
            }
        }
    }

    override suspend fun clearGrowth() {
        withContext(dispatcher) {
            db.transaction {
                db.personaQueries.clearGrowth()
                db.personaQueries.clearGrowthHistory()
            }
        }
    }

    private fun Persona_growth?.decodeGrowth(): PersonaGrowth? = this?.let { row ->
        runCatching { json.decodeFromString(PersonaGrowth.serializer(), row.payload) }.getOrNull()
    }

    private fun com.memi.data.db.Persona_growth_history.toRecord(): PersonaGrowthRecord? =
        runCatching {
            PersonaGrowthRecord(
                version = version.toInt(),
                reason = reason,
                growth = json.decodeFromString(PersonaGrowth.serializer(), payload),
                createdAt = created_at,
            )
        }.getOrNull()

    private fun Persona_core?.decodeCore(): PersonaCore? = this?.let { row ->
        runCatching {
            json.decodeFromString(PersonaCore.serializer(), row.payload)
        }.getOrNull()
            // 早期版本漏拷了「称呼」，这里把旧默认值补成所选底色的那一句。
            // 幂等，读的时候顺手修，不用改表结构。
            ?.let(PersonaMigration::repairLegacyAddressStyle)
    }

    private fun decodeState(payload: String): DynamicState? = runCatching {
        json.decodeFromString(DynamicState.serializer(), payload)
    }.getOrNull()

    private companion object {
        const val DEFAULT_ID = "default"
    }
}
