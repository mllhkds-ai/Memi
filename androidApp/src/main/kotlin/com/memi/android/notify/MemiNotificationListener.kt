package com.memi.android.notify

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationClassifier
import com.memi.domain.notification.NotificationEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 只读通知监听：把通知落成本地计数，不撤回、不改写、不自动回复。
 *
 * 用户没打开「通知摘要」时这里直接 return，连库都不碰；
 * 这样「默认关闭」是采集层面的关闭，不是 UI 层面的假开关。
 */
class MemiNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val labels = ConcurrentHashMap<String, String>()

    private val store: NotificationStore?
        get() = runCatching { GlobalContext.get().get<NotificationStore>() }.getOrNull()
    private val toggles: FeatureToggleRepository?
        get() = runCatching { GlobalContext.get().get<FeatureToggleRepository>() }.getOrNull()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        if (notification.packageName == packageName) return
        if (toggles?.toggles?.value?.notificationDigest != true) return
        val store = store ?: return
        scope.launch {
            runCatching { store.record(toEntry(notification)) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun toEntry(sbn: StatusBarNotification): NotificationEntry {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            ?.trim()
            ?.take(MAX_TITLE_CHARS)
            ?.takeIf { it.isNotEmpty() }
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
            ?.toString()
            ?.trim()
            ?.take(MAX_CLASSIFY_CHARS)
        val category = NotificationClassifier.classify(
            packageName = sbn.packageName,
            title = title,
            text = text,
            systemCategory = sbn.notification.category,
        )
        return NotificationEntry(
            packageName = sbn.packageName,
            appLabel = appLabel(sbn.packageName),
            category = category,
            title = if (category == NotificationCategory.OTP) null else title,
            postedAt = sbn.postTime,
            ongoing = sbn.isOngoing,
            clearable = sbn.isClearable,
        )
    }

    private fun appLabel(packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
    }

    private companion object {
        const val MAX_TITLE_CHARS = 80
        const val MAX_CLASSIFY_CHARS = 240
    }
}
