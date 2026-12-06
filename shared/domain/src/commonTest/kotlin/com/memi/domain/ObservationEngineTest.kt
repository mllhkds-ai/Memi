package com.memi.domain

import com.memi.domain.insight.AppUsage
import com.memi.domain.insight.ObservationEngine
import com.memi.domain.insight.ObservationKind
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationDigest
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObservationEngineTest {

    @Test
    fun `unavailable usage produces no usage observation`() {
        val observations = ObservationEngine.observe(
            UsageSnapshot(available = false, lateNightDays = 5, todayMinutes = 600),
            digest = null,
        )
        assertTrue(observations.isEmpty())
        assertTrue(ObservationEngine.render(observations).contains("平静"))
    }

    @Test
    fun `late night and app binge are surfaced`() {
        val usage = UsageSnapshot(
            available = true,
            days = 7,
            todayMinutes = 300,
            topApps = listOf(AppUsage("com.example.shortvideo", "短视频", 150)),
            lateNightDays = 3,
        )
        val observations = ObservationEngine.observe(usage, digest = null)

        assertEquals(ObservationKind.LATE_NIGHT, observations.first().kind)
        assertTrue(observations.any { it.kind == ObservationKind.APP_BINGE })
        val rendered = ObservationEngine.render(observations)
        assertTrue(rendered.contains("3 天"))
        assertTrue(rendered.contains("短视频"))
    }

    @Test
    fun `notification overload uses the digest`() {
        val entries = (1..70).map {
            NotificationEntry(
                packageName = "com.tencent.mm",
                appLabel = "微信",
                category = NotificationCategory.SOCIAL,
                title = "消息",
                postedAt = it.toLong(),
            )
        }
        val digest: NotificationDigest = NotificationDigestBuilder.build(entries)
        val observations = ObservationEngine.observe(usage = null, digest = digest)

        assertEquals(1, observations.size)
        assertEquals(ObservationKind.NOTIFICATION_OVERLOAD, observations.first().kind)
        assertTrue(observations.first().text.contains("70"))
    }

    @Test
    fun `a calm day stays quiet`() {
        val usage = UsageSnapshot(available = true, todayMinutes = 40, lateNightDays = 0)
        assertTrue(ObservationEngine.observe(usage, digest = null).isEmpty())
    }
}
