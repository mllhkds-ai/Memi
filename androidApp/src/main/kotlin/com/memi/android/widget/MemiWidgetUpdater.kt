package com.memi.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.memi.android.MainActivity
import com.memi.android.R
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.TimerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MemiWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        MemiWidgetUpdater.update(context, appWidgetIds)
    }

    override fun onEnabled(context: Context) {
        MemiWidgetUpdater.updateAll(context)
    }
}

/**
 * 桌面小组件的刷新入口。
 *
 * 只读 persona / timer / 首条会话时间，不碰聊天内容；
 * 每 30 分钟系统刷新一次，排/取消提醒时再主动刷一次。
 */
object MemiWidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(
            ComponentName(context, MemiWidgetProvider::class.java),
        )
        update(context, ids)
    }

    fun update(context: Context, ids: IntArray) {
        if (ids.isEmpty()) return
        val appContext = context.applicationContext
        scope.launch {
            val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
            val persona = runCatching { koin.get<PersonaRepository>().core() }.getOrNull()
            val timers = runCatching { koin.get<TimerRepository>().all() }.getOrNull().orEmpty()
            val firstAt = runCatching { koin.get<ConversationRepository>().firstSessionAt() }
                .getOrNull()

            val now = System.currentTimeMillis()
            val next = timers.filter { it.triggerAt > now }.minByOrNull { it.triggerAt }
            val name = persona?.name?.takeIf { it.isNotBlank() } ?: "米米"
            val days = firstAt?.let { ((now - it) / DAY_MS).toInt() + 1 }?.coerceAtLeast(1)
            val title = if (days != null && days > 1) "$name · 第 $days 天" else name
            val body = next?.let { timer ->
                val label = timer.label?.takeIf { it.isNotBlank() }
                "下一个提醒 ${formatTime(timer.triggerAt, now)}" + (label?.let { " · $it" } ?: "")
            } ?: "今天没有排着的提醒"

            val views = RemoteViews(appContext.packageName, R.layout.widget_memi)
            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(R.id.widget_body, body)
            views.setOnClickPendingIntent(R.id.widget_root, openApp(appContext))
            runCatching {
                AppWidgetManager.getInstance(appContext)?.updateAppWidget(ids, views)
            }
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun formatTime(triggerAt: Long, now: Long): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = triggerAt }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val tomorrow = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val clock = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(triggerAt))
        return when {
            sameDay(calendar, today) -> "今天 $clock"
            sameDay(calendar, tomorrow) -> "明天 $clock"
            else -> SimpleDateFormat("M/d HH:mm", Locale.CHINA).format(Date(triggerAt))
        }
    }

    private fun sameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
