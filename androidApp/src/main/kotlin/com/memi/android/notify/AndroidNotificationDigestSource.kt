package com.memi.android.notify

import com.memi.domain.notification.NotificationDigest
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationDigestSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

class AndroidNotificationDigestSource(
    private val store: NotificationStore,
) : NotificationDigestSource {

    override suspend fun today(): NotificationDigest = withContext(Dispatchers.IO) {
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        NotificationDigestBuilder.build(store.entriesSince(start))
    }

    override suspend fun between(startMillis: Long, endMillis: Long): NotificationDigest =
        withContext(Dispatchers.IO) {
            NotificationDigestBuilder.build(store.entriesBetween(startMillis, endMillis))
        }
}
