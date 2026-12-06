package com.memi.android.tool

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.TimerRepository

/**
 * 倒计时闹钟的唯一入口。
 *
 * 执行器负责"排一个"，重启接收器负责"排回来"，两边必须用同一套
 * PendingIntent（同组件 + 同 requestCode），否则取消时找不到原来那一个。
 */
object TimerScheduler {

    private const val TAG = "MemiTimer"

    /** 设备关机期间错过的提醒，开机后仍然值得提一句；再久就只清理不打扰。 */
    const val MISSED_WINDOW_MS = 12L * 60 * 60 * 1000

    /** 排上闹钟，返回系统是否允许精确闹钟。 */
    fun schedule(context: Context, timer: PendingTimer, petName: String): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val pendingIntent = pendingIntent(context, timer, petName)
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        try {
            if (exactAllowed) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    timer.triggerAt,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    timer.triggerAt,
                    pendingIntent,
                )
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "exact alarm denied, fallback to inexact", error)
            Diagnostics.warn(
                "timer.exact_denied",
                mapOf("notificationId" to timer.notificationId.toString()),
                error.message,
            )
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                timer.triggerAt,
                pendingIntent,
            )
            return false
        }
        Diagnostics.info(
            "timer.schedule",
            mapOf(
                "notificationId" to timer.notificationId.toString(),
                "minutes" to timer.minutes.toString(),
                "exact" to exactAllowed.toString(),
            ),
        )
        return exactAllowed
    }

    fun cancel(context: Context, notificationId: Int) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        // PendingIntent 的匹配不看 extras，同组件 + 同 requestCode 就能定位到原来那一个。
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId,
            Intent(context, TimerAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
        Log.i(TAG, "timer cancelled: $notificationId")
        Diagnostics.info("timer.cancel", mapOf("notificationId" to notificationId.toString()))
    }

    /**
     * 开机或进程重启后，把库里的提醒重新排回去。
     *
     * 三种情况：
     * - 还没到点：重新排闹钟；
     * - 已经到点但在宽限窗口内：立刻补一条通知（关机期间错过的）；
     * - 早就过了：只清理，不打扰。
     *
     * 开机时应用启动和开机广播会各调一次，用一把门闩保证只跑一遍，
     * 否则错过的提醒会连响两次。
     */
    suspend fun restore(context: Context, repository: TimerRepository, petName: String) {
        if (!restoreGuard.compareAndSet(false, true)) return
        try {
            val now = System.currentTimeMillis()
            val timers = runCatching { repository.all() }.getOrDefault(emptyList())
            if (timers.isEmpty()) return
            Log.i(TAG, "restoring ${timers.size} timer(s)")
            Diagnostics.info("timer.restore", mapOf("count" to timers.size.toString()))
            timers.forEach { timer ->
                when {
                    timer.triggerAt > now -> schedule(context, timer, petName)
                    now - timer.triggerAt <= MISSED_WINDOW_MS -> {
                        TimerNotifications.showTimer(
                            context = context,
                            notificationId = timer.notificationId,
                            label = timer.label,
                            minutes = timer.minutes,
                            petName = petName,
                        )
                        runCatching { repository.remove(timer.notificationId) }
                    }
                    else -> runCatching { repository.remove(timer.notificationId) }
                }
            }
        } finally {
            restoreGuard.set(false)
        }
    }

    private val restoreGuard = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun pendingIntent(context: Context, timer: PendingTimer, petName: String): PendingIntent {
        val intent = Intent(context, TimerAlarmReceiver::class.java).apply {
            putExtra(TimerAlarmReceiver.EXTRA_LABEL, timer.label)
            putExtra(TimerAlarmReceiver.EXTRA_MINUTES, timer.minutes)
            putExtra(TimerAlarmReceiver.EXTRA_NOTIFICATION_ID, timer.notificationId)
            putExtra(TimerAlarmReceiver.EXTRA_PET_NAME, petName)
        }
        return PendingIntent.getBroadcast(
            context,
            timer.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
