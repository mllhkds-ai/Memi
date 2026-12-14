package com.memi.android.notify

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationClassifier
import com.memi.domain.notification.NotificationEntry
import com.memi.domain.notification.NotificationSignal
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

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (toggles?.toggles?.value?.notificationDigest != true) return
        val store = store ?: return
        val activeKeys = runCatching {
            activeNotifications.orEmpty().map { it.key }.toSet()
        }.getOrNull() ?: return
        scope.launch {
            runCatching { store.reconcileActive(activeKeys) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        if (notification.packageName == packageName) return
        if (toggles?.toggles?.value?.notificationDigest != true) return
        val entry = toEntry(notification) ?: return
        val store = store ?: return
        scope.launch {
            runCatching { store.record(entry) }
        }
    }

    /**
     * 通知被划掉后清掉「还在」的标记：同一个 key 再出现是一条新消息。
     * 音乐/播放/下载等不计入的 key 本来就没有记录，这里什么也不会发生。
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        if (notification.packageName == packageName) return
        if (toggles?.toggles?.value?.notificationDigest != true) return
        val store = store ?: return
        scope.launch {
            runCatching { store.markRemoved(notification.key) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 不是消息通知（播放、进度、系统状态等）返回 null，连库都不碰。 */
    private fun toEntry(sbn: StatusBarNotification): NotificationEntry? {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            ?.trim()
            ?.take(MAX_TITLE_CHARS)
            ?.takeIf { it.isNotEmpty() }
        val text = (
            extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            )
            ?.toString()
            ?.trim()
            ?.take(MAX_CLASSIFY_CHARS)
        val systemCategory = sbn.notification.category
        // 媒体播放通知有时只用了 MediaStyle 样式，没有挂 MediaSession token，这里一起认出来。
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val isMediaTemplate = template?.contains("MediaStyle", ignoreCase = true) == true
        val signal = NotificationSignal(
            packageName = sbn.packageName,
            title = title,
            text = text,
            systemCategory = systemCategory,
            ongoing = sbn.isOngoing ||
                sbn.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            groupSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            // Notification.mediaSession 不是公开字段，媒体会话的 token 在 extras 里。
            hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) || isMediaTemplate,
            hasProgress = extras.containsKey(Notification.EXTRA_PROGRESS),
            hasMessageStyle = extras.containsKey(Notification.EXTRA_MESSAGES) ||
                extras.containsKey(Notification.EXTRA_HISTORIC_MESSAGES),
        )
        if (!NotificationClassifier.isMessageNotification(signal)) return null
        val category = NotificationClassifier.classify(
            packageName = sbn.packageName,
            title = title,
            text = text,
            systemCategory = systemCategory,
        )
        return NotificationEntry(
            packageName = sbn.packageName,
            appLabel = appLabel(sbn.packageName),
            category = category,
            title = if (category == NotificationCategory.OTP) null else title,
            postedAt = sbn.postTime,
            ongoing = sbn.isOngoing,
            clearable = sbn.isClearable,
            key = sbn.key,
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
