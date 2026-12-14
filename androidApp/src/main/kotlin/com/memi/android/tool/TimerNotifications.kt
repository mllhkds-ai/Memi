package com.memi.android.tool

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.memi.android.MainActivity
import com.memi.android.R

object TimerNotifications {
    const val CHANNEL_ID = "memi_timer"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "到点提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "计时器和到点提醒"
        }
        manager.createNotificationChannel(channel)
    }

    fun showTimer(
        context: Context,
        notificationId: Int,
        label: String?,
        minutes: Int,
        petName: String = com.memi.domain.model.PersonaDraft.DEFAULT_NAME,
    ) {
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val text = when {
            !label.isNullOrBlank() -> "该${label}啦"
            minutes > 0 -> "${minutes} 分钟到了"
            else -> "时间到了"
        }
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notification)
            .setContentTitle("$petName 提醒你")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        runCatching { manager.notify(notificationId, notification) }
    }
}
