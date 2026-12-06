package com.memi.data

import com.memi.data.db.MemiDatabase
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.TimerRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SqlTimerRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TimerRepository {

    override suspend fun save(timer: PendingTimer) {
        withContext(dispatcher) {
            db.timerQueries.insertTimer(
                notification_id = timer.notificationId.toLong(),
                trigger_at = timer.triggerAt,
                minutes = timer.minutes.toLong(),
                label = timer.label,
                created_at = timer.createdAt,
            )
        }
    }

    override suspend fun remove(notificationId: Int) {
        withContext(dispatcher) {
            db.timerQueries.deleteTimer(notificationId.toLong())
        }
    }

    override suspend fun all(): List<PendingTimer> = withContext(dispatcher) {
        db.timerQueries.allTimers().executeAsList().map { it.toDomain() }
    }

    override suspend fun byNotificationId(notificationId: Int): PendingTimer? =
        withContext(dispatcher) {
            db.timerQueries.timerById(notificationId.toLong()).executeAsOneOrNull()?.toDomain()
        }

    override suspend fun due(nowMillis: Long): List<PendingTimer> = withContext(dispatcher) {
        db.timerQueries.dueTimers(nowMillis).executeAsList().map { it.toDomain() }
    }

    private fun com.memi.data.db.Timer_alarm.toDomain(): PendingTimer = PendingTimer(
        notificationId = notification_id.toInt(),
        triggerAt = trigger_at,
        minutes = minutes.toInt(),
        label = label,
        createdAt = created_at,
    )
}
