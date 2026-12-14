package com.memi.android.proactive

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
import com.memi.domain.model.ProactiveSuggestion

object ProactiveNotifications {
    const val CHANNEL_ID = "memi_proactive"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "主动提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = "日程临近等主动提醒" }
        manager.createNotificationChannel(channel)
    }

    fun show(
        context: Context,
        suggestion: ProactiveSuggestion,
        petName: String = com.memi.domain.model.PersonaDraft.DEFAULT_NAME,
    ) {
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val openApp = PendingIntent.getActivity(
            context,
            suggestion.id.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notification)
            .setContentTitle("$petName · ${suggestion.title}")
            .setContentText(suggestion.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(suggestion.body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        runCatching { manager.notify(suggestion.id.hashCode(), notification) }
    }
}
