package com.memi.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.memi.android.MainActivity
import com.memi.android.R
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.health.HealthDataSource
import com.memi.domain.model.PersonaDraft
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.TimerRepository
import com.memi.ui.navigation.AppPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.context.GlobalContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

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

    /** 用户拖动小组件边框时立刻按新尺寸换布局，不等下一次周期刷新。 */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        MemiWidgetUpdater.update(context, intArrayOf(appWidgetId))
    }
}

/**
 * 桌面小组件的刷新入口。
 *
 * 只读聚合信息：persona / 待办提醒 / 相伴天数 / 今日步数与睡眠 / 今日消息通知数，
 * 不读取聊天内容、通知正文。小、中、大三档布局按尺寸自动切换。
 */
object MemiWidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private enum class WidgetSize {
        SMALL,
        MEDIUM,
        LARGE,
    }

    private data class WidgetData(
        val title: String,
        val shortTitle: String,
        val next: PendingTimer?,
        val nextLabel: String,
        val shortReminderLabel: String,
        val secondLabel: String?,
        val stepsValue: String,
        val sleepValue: String,
        val notificationsValue: String,
    )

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
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        scope.launch {
            val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
            val data = loadData(koin)
            val grouped = mutableMapOf<WidgetSize, MutableList<Int>>()
            ids.forEach { id ->
                val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
                val size = sizeFor(options)
                grouped.getOrPut(size) { mutableListOf() } += id
            }
            grouped.forEach { (size, widgetIds) ->
                val views = buildViews(appContext, size, data)
                runCatching {
                    manager.updateAppWidget(widgetIds.toIntArray(), views)
                }
            }
        }
    }

    private suspend fun loadData(koin: Koin): WidgetData {
        val now = System.currentTimeMillis()
        val persona = runCatching { koin.get<PersonaRepository>().core() }.getOrNull()
        val timers = runCatching { koin.get<TimerRepository>().all() }.getOrNull().orEmpty()
        val upcoming = timers.filter { it.triggerAt > now }.sortedBy { it.triggerAt }
        val firstAt = runCatching { koin.get<ConversationRepository>().firstSessionAt() }.getOrNull()
        val toggles = runCatching { koin.get<FeatureToggleRepository>().toggles.value }.getOrNull()

        // 健康与通知都只在用户的开关打开时才读；关掉时展示“—”，不伪造 0。
        val health = if (toggles?.healthData == true) {
            runCatching { koin.get<HealthDataSource>().snapshot() }.getOrNull()
        } else {
            null
        }
        val digest = if (toggles?.notificationDigest == true) {
            runCatching { koin.get<NotificationDigestSource>().today() }.getOrNull()
        } else {
            null
        }

        val name = persona?.name?.takeIf { it.isNotBlank() } ?: PersonaDraft.DEFAULT_NAME
        val days = firstAt?.let { ((now - it) / DAY_MS).toInt() + 1 }?.coerceAtLeast(1)
        val title = if (days != null && days > 1) "$name · 第 $days 天" else name
        val next = upcoming.firstOrNull()
        val second = upcoming.getOrNull(1)
        val nextLabel = next?.let { reminderLabel(it, now) } ?: "今天没有排着的提醒"
        val shortReminderLabel = next
            ?.label
            ?.takeIf { it.isNotBlank() }
            ?: if (next != null) "提醒" else "暂无提醒"
        val secondLabel = second?.let { timer ->
            val label = timer.label?.takeIf { it.isNotBlank() }
            buildString {
                append("之后")
                label?.let { append(" · ").append(it) }
                append(" · ").append(formatTime(timer.triggerAt, now))
            }
        }
        val healthSnapshot = health?.takeIf { it.available }
        val stepsValue = healthSnapshot?.let { formatSteps(it.stepsToday) } ?: DASH
        val sleepValue = healthSnapshot?.sleepMinutesLastNight?.let(::formatSleep) ?: DASH
        val notificationsValue = if (toggles?.notificationDigest == true) {
            digest?.let { "${it.total} 条" } ?: DASH
        } else {
            DASH
        }

        return WidgetData(
            title = title,
            shortTitle = name,
            next = next,
            nextLabel = nextLabel,
            shortReminderLabel = shortReminderLabel,
            secondLabel = secondLabel,
            stepsValue = stepsValue,
            sleepValue = sleepValue,
            notificationsValue = notificationsValue,
        )
    }

    private fun buildViews(
        context: Context,
        size: WidgetSize,
        data: WidgetData,
    ): RemoteViews {
        val layout = when (size) {
            WidgetSize.SMALL -> R.layout.widget_memi_small
            WidgetSize.MEDIUM -> R.layout.widget_memi
            WidgetSize.LARGE -> R.layout.widget_memi_large
        }
        val views = RemoteViews(context.packageName, layout)
        views.setTextViewText(
            R.id.widget_title,
            if (size == WidgetSize.SMALL) data.shortTitle else data.title,
        )
        views.setTextViewText(
            R.id.widget_reminder_label,
            if (size == WidgetSize.SMALL) data.shortReminderLabel else data.nextLabel,
        )

        val next = data.next
        if (next != null) {
            views.setViewVisibility(R.id.widget_countdown, View.VISIBLE)
            val remaining = (next.triggerAt - System.currentTimeMillis()).coerceAtLeast(0L)
            val base = SystemClock.elapsedRealtime() + remaining
            views.setChronometer(R.id.widget_countdown, base, null, true)
            views.setChronometerCountDown(R.id.widget_countdown, true)
        } else {
            views.setViewVisibility(R.id.widget_countdown, View.GONE)
        }

        if (size != WidgetSize.SMALL) {
            views.setTextViewText(R.id.widget_steps_value, data.stepsValue)
            views.setTextViewText(R.id.widget_notifications_value, data.notificationsValue)
        }
        if (size == WidgetSize.LARGE) {
            views.setTextViewText(R.id.widget_sleep_value, data.sleepValue)
            views.setViewVisibility(
                R.id.widget_reminder_extra,
                if (data.secondLabel != null) View.VISIBLE else View.GONE,
            )
            data.secondLabel?.let { views.setTextViewText(R.id.widget_reminder_extra, it) }
        }
        // 不同区域跳不同页面：名字/提醒进对话，步数/睡眠/通知进生活页；提醒区域再打开「事件」箱。
        views.setOnClickPendingIntent(
            R.id.widget_root,
            openApp(context, AppPage.CHAT, requestCode = REQUEST_CHAT),
        )
        views.setOnClickPendingIntent(
            R.id.widget_title,
            openApp(context, AppPage.CHAT, requestCode = REQUEST_CHAT),
        )
        views.setOnClickPendingIntent(
            R.id.widget_reminder_group,
            openApp(context, AppPage.CHAT, openCards = true, requestCode = REQUEST_CHAT_CARDS),
        )
        if (size != WidgetSize.SMALL) {
            views.setOnClickPendingIntent(
                R.id.widget_steps_group,
                openApp(context, AppPage.LIFE, requestCode = REQUEST_LIFE_HEALTH),
            )
            views.setOnClickPendingIntent(
                R.id.widget_notifications_group,
                openApp(context, AppPage.LIFE, requestCode = REQUEST_LIFE_NOTIFICATIONS),
            )
        }
        if (size == WidgetSize.LARGE) {
            views.setOnClickPendingIntent(
                R.id.widget_sleep_group,
                openApp(context, AppPage.LIFE, requestCode = REQUEST_LIFE_HEALTH),
            )
            views.setOnClickPendingIntent(
                R.id.widget_reminder_extra,
                openApp(context, AppPage.CHAT, openCards = true, requestCode = REQUEST_CHAT_CARDS),
            )
        }
        return views
    }

    private fun sizeFor(options: Bundle?): WidgetSize {
        if (options == null) return WidgetSize.MEDIUM
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            .takeIf { it > 0 }
            ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            .takeIf { it > 0 }
            ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        if (width <= 0 || height <= 0) return WidgetSize.MEDIUM
        return when {
            height < 100 -> WidgetSize.SMALL
            width >= 250 && height >= 180 -> WidgetSize.LARGE
            else -> WidgetSize.MEDIUM
        }
    }

    private fun reminderLabel(timer: PendingTimer, now: Long): String = buildString {
        append("下一个提醒")
        timer.label?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
        append(" · ").append(formatTime(timer.triggerAt, now))
    }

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

    private fun formatSteps(steps: Int): String {
        val safe = steps.coerceAtLeast(0)
        if (safe < 10_000) return "$safe 步"
        val tenths = (safe / 1000.0).roundToInt()
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0) "${whole}万步" else "${whole}.${fraction}万步"
    }

    private fun formatSleep(minutes: Int): String {
        if (minutes < 60) return "$minutes 分钟"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分"
    }

    private fun openApp(
        context: Context,
        page: AppPage,
        openCards: Boolean = false,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_WIDGET_DESTINATION, page.route)
            if (openCards) {
                putExtra(MainActivity.EXTRA_WIDGET_OPEN_CARDS, true)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val REQUEST_CHAT = 9100
    private const val REQUEST_CHAT_CARDS = 9101
    private const val REQUEST_LIFE_HEALTH = 9102
    private const val REQUEST_LIFE_NOTIFICATIONS = 9103

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val DASH = "—"
}
