package com.memi.android.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.notification.DigestScheduler
import java.util.Calendar

/**
 * 每晚 22:00 的通知摘要。
 *
 * 只做「到点拉起一个 receiver」这一件事；要不要发、有没有数据、通知权限是否在，
 * 都由 receiver 再判断。这样用户关掉功能后，残留的闹钟也不会偷偷打扰。
 */
object NotificationDigestScheduler {

    private const val REQUEST_CODE = 9102
    private const val HOUR = 22
    private const val MINUTE = 0

    fun refresh(context: Context, enabled: Boolean) {
        if (enabled) schedule(context) else cancel(context)
    }

    fun schedule(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = pendingIntent(context)
        val triggerAt = nextTriggerAt()
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                alarm.canScheduleExactAlarms()
            if (exact) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        }
    }

    fun cancel(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarm.cancel(pendingIntent(context)) }
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, DailyDigestReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun nextTriggerAt(): Long {
        val now = Calendar.getInstance()
        val target = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, HOUR)
            set(Calendar.MINUTE, MINUTE)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!target.after(now)) target.add(Calendar.DAY_OF_YEAR, 1)
        return target.timeInMillis
    }
}

/** 绑定开关与调度的薄实现，放进 Koin 给 LifeViewModel 用。 */
class AndroidDigestScheduler(
    context: Context,
    private val featureToggleRepository: FeatureToggleRepository,
) : DigestScheduler {

    private val appContext = context.applicationContext

    override fun refresh() {
        val toggles = featureToggleRepository.toggles.value
        NotificationDigestScheduler.refresh(
            context = appContext,
            enabled = toggles.notificationDigest && toggles.autoDigest,
        )
    }
}
