package com.memi.domain

import com.memi.domain.health.HealthPermissions
import com.memi.domain.health.HealthSnapshot
import com.memi.domain.health.HealthWorkout
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HealthSnapshotTest {

    @Test
    fun `empty snapshot has nothing to show`() {
        val snapshot = HealthSnapshot(available = true)
        assertFalse(snapshot.hasData)
        assertFalse(snapshot.hasWatchData)
    }

    @Test
    fun `watch data and workout count as health data`() {
        val snapshot = HealthSnapshot(
            available = true,
            stepsWeek = 3200,
            workouts = listOf(HealthWorkout(label = "跑步", startAt = 1L, minutes = 30)),
            devices = listOf("HUAWEI WATCH GT 5"),
        )
        assertTrue(snapshot.hasData)
        assertTrue(snapshot.hasWatchData)
    }

    @Test
    fun `step permission is the minimum needed to read`() {
        assertTrue(HealthPermissions.READ_ALL.contains(HealthPermissions.REQUIRED_FOR_ACCESS))
        assertTrue(HealthPermissions.READ_ALL.contains(HealthPermissions.READ_SLEEP))
    }
}
