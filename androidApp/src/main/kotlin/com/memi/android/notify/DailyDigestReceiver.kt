package com.memi.android.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.model.PersonaDraft
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.repository.PersonaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 每晚 22:00 的摘要落点。
 *
 * 先查开关、通知权限和当天数据，再决定发不发；发完把明天的闹钟排回去。
 */
class DailyDigestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
                val toggles = runCatching { koin.get<FeatureToggleRepository>() }.getOrNull()
                val current = toggles?.toggles?.value
                if (current?.notificationDigest != true || !current.autoDigest) return@launch
                if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
                    return@launch
                }
                val source = runCatching { koin.get<NotificationDigestSource>() }.getOrNull()
                    ?: return@launch
                val digest = runCatching { source.today() }.getOrNull() ?: return@launch
                if (digest.isEmpty) return@launch
                val assistantName = runCatching {
                    koin.get<PersonaRepository>().core().name
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: PersonaDraft.DEFAULT_NAME
                DailyDigestNotifications.show(
                    context = appContext,
                    text = NotificationDigestBuilder.render(digest),
                    petName = assistantName,
                )
                Log.i(TAG, "daily digest posted: ${digest.total} notifications")
            } catch (error: Throwable) {
                Log.w(TAG, "daily digest failed", error)
            } finally {
                // 不管这次发没发，都把明天 22:00 排上；开关关掉时 refresh 会取消。
                runCatching {
                    GlobalContext.get().get<DigestScheduler>().refresh()
                }
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MemiDigest"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
