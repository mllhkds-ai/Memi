package com.memi.android.tool

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CalendarContract
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.memi.android.widget.MemiWidgetUpdater
import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.insight.ObservationEngine
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.repository.PendingTimer
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.CalendarRange
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tier 1 计时器：AlarmManager + 通知，纯端侧、无网络。
 * 精确闹钟权限不可用时自动退回允许空闲唤醒的近似闹钟。
 *
 * 排上的闹钟会同步写进 [TimerRepository]：AlarmManager 能扛住进程被杀，
 * 扛不住关机重启，重启后只能靠这张表把提醒重新排回去。
 */
class AndroidToolExecutor(
    context: Context,
    private val personaRepository: com.memi.domain.repository.PersonaRepository? = null,
    private val timerRepository: com.memi.domain.repository.TimerRepository? = null,
    private val usageStatsSource: UsageStatsSource? = null,
    private val notificationDigestSource: NotificationDigestSource? = null,
    private val featureToggleRepository: FeatureToggleRepository? = null,
) : AssistantToolExecutor {
    private val appContext = context.applicationContext

    override suspend fun setTimer(minutes: Int, label: String?): ToolExecution =
        setTimerAt(System.currentTimeMillis() + minutes * 60_000L, label)

    override suspend fun setTimerAt(triggerAt: Long, label: String?): ToolExecution {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ToolExecution(
                success = false,
                message = "还没有通知权限，去系统设置里允许 Memi 发送通知后再试",
                kind = ToolKind.TIMER,
                nextStep = "去设置里允许通知，再跟我说一次",
            )
        }

        val now = System.currentTimeMillis()
        if (triggerAt <= now) {
            return ToolExecution(
                success = false,
                message = "这个时间已经过了，换一个吧",
                kind = ToolKind.TIMER,
                nextStep = "跟我说一个新的时间",
            )
        }
        val minutes = ((triggerAt - now + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        val notificationId = allocateNotificationId()
        val petName = runCatching { personaRepository?.core()?.name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: com.memi.domain.model.PersonaDraft.DEFAULT_NAME
        val timer = PendingTimer(
            notificationId = notificationId,
            triggerAt = triggerAt,
            minutes = minutes,
            label = label,
            createdAt = System.currentTimeMillis(),
        )

        val exactAllowed = TimerScheduler.schedule(appContext, timer, petName)
        // 先落库再回话：闹钟已经排上了，记录不能因为后面出错而丢。
        runCatching { timerRepository?.save(timer) }
            .onFailure { Log.e("MemiTimer", "persist timer failed", it) }
        MemiWidgetUpdater.updateAll(appContext)

        val durationText = when {
            minutes >= 60 && minutes % 60 != 0 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
            minutes >= 60 -> "${minutes / 60} 小时"
            else -> "$minutes 分钟"
        }
        val message = buildString {
            append(if (label.isNullOrBlank()) "${durationText}后提醒你" else "${durationText}后提醒你$label")
            if (!exactAllowed) append("（系统未允许精确提醒，可能会晚几分钟）")
        }
        Log.i("MemiTimer", "timer scheduled in $minutes min, label=$label, exact=$exactAllowed")
        return ToolExecution(
            success = true,
            message = message,
            kind = ToolKind.TIMER,
            data = ToolData.Timer(
                triggerAt = triggerAt,
                notificationId = notificationId,
                minutes = minutes,
                label = label,
            ),
        )
    }

    override suspend fun cancelTimer(notificationId: Int): Boolean {
        TimerScheduler.cancel(appContext, notificationId)
        runCatching { timerRepository?.remove(notificationId) }
        runCatching { NotificationManagerCompat.from(appContext).cancel(notificationId) }
        MemiWidgetUpdater.updateAll(appContext)
        Log.i("MemiTimer", "timer cancelled: $notificationId")
        return true
    }

    /**
     * 通知 id 同时也是 PendingIntent 的 requestCode，撞了会把上一个提醒顶掉。
     * 时间戳取秒级、再叠一层随机，并用库里的现有记录兜底去重。
     */
    private suspend fun allocateNotificationId(): Int {
        val repository = timerRepository
        repeat(8) {
            val candidate = ((System.currentTimeMillis() / 1000L) % 1_000_000L * 1000L +
                kotlin.random.Random.nextInt(1000)).toInt()
            val taken = runCatching { repository?.byNotificationId(candidate) != null }
                .getOrDefault(false)
            if (!taken) return candidate
        }
        return kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
    }

    override suspend fun queryCalendar(range: CalendarRange): ToolExecution {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ToolExecution(
                success = false,
                message = "还没有日历权限，去设置里允许读取日历后再试",
                kind = ToolKind.CALENDAR_QUERY,
            )
        }

        return try {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(range.startMillis.toString())
                .appendPath(range.endMillis.toString())
                .build()
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY,
            )
            val singleDay = range.endMillis - range.startMillis <= SINGLE_DAY_WINDOW_MS
            val timeFormat = SimpleDateFormat(
                if (singleDay) "HH:mm" else "M/d HH:mm",
                Locale.CHINA,
            )
            val display = mutableListOf<String>()
            var total = 0
            appContext.contentResolver.query(
                uri,
                projection,
                "(${CalendarContract.Instances.STATUS} IS NULL OR ${CalendarContract.Instances.STATUS} != ${CalendarContract.Events.STATUS_CANCELED})",
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                val titleIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val allDayIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
                while (cursor.moveToNext() && total < MAX_SCANNED_EVENTS) {
                    total++
                    if (display.size >= MAX_DISPLAY_EVENTS) continue
                    val title = cursor.getString(titleIndex)?.trim()
                        ?.takeIf { it.isNotEmpty() }?.take(MAX_TITLE_CHARS) ?: "未命名日程"
                    val time = if (cursor.getInt(allDayIndex) != 0) {
                        "全天"
                    } else {
                        timeFormat.format(Date(cursor.getLong(beginIndex)))
                    }
                    display += "$time $title"
                }
            }

            val message = when {
                display.isEmpty() -> "${range.label}没有日程安排。"
                total > display.size -> "${range.label}有 $total 个日程：" +
                    display.joinToString("；") + "；还有 ${total - display.size} 个未列出。"
                else -> "${range.label}有 ${display.size} 个日程：" + display.joinToString("；") + "。"
            }
            Log.i(TAG, "calendar query ${range.label}: $total events")
            ToolExecution(success = true, message = message, kind = ToolKind.CALENDAR_QUERY)
        } catch (error: SecurityException) {
            ToolExecution(
                success = false,
                message = "读取日历被系统拒绝了，请在设置里授权日历权限",
                kind = ToolKind.CALENDAR_QUERY,
            )
        } catch (error: Exception) {
            Log.e(TAG, "calendar query failed", error)
            ToolExecution(
                success = false,
                message = error.message ?: "读取日历失败",
                kind = ToolKind.CALENDAR_QUERY,
            )
        }
    }

    override suspend fun createCalendarEvent(draft: CalendarEventDraft): ToolExecution {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.WRITE_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ToolExecution(
                success = false,
                message = "还没有日历写入权限，去系统设置里允许写入日历后再试",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "去设置里允许写日历，再试一次",
            )
        }

        // 时间与时区先归一化：系统日历对这两项最挑，脏值会直接抛 IllegalArgumentException。
        val start = draft.startMillis
        val end = draft.endMillis.coerceAtLeast(start + MIN_EVENT_DURATION_MS)
        val zone = normalizeTimeZone(draft.timezone)
        val title = draft.title.trim().take(MAX_EVENT_TITLE_CHARS).ifBlank { "新日程" }
        val location = draft.location?.trim()?.takeIf { it.isNotEmpty() }

        return try {
            val calendarId = findWritableCalendar()
            if (calendarId == null) {
                // 设备上一个可写日历都没有（常见于还没登录任何账户的新机器）。
                // 直接插入必然失败，改成把这件事交给系统日历应用，至少用户能当场保存。
                val opened = openSystemCalendarInsert(title, start, end, zone, location)
                Log.w(TAG, "no writable calendar; handed off to system calendar=$opened")
                return ToolExecution(
                    success = false,
                    message = if (opened) {
                        "这台设备还没有可写入的日历，已经帮你打开日历应用，在那边点保存就行"
                    } else {
                        "这台设备还没有可写入的日历，先在系统日历里添加一个账户"
                    },
                    kind = ToolKind.CALENDAR_WRITE,
                    nextStep = if (opened) {
                        "在打开的日历界面里点保存"
                    } else {
                        "打开系统日历，添加一个账户后再跟我说一次"
                    },
                )
            }

            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, zone)
                put(CalendarContract.Events.EVENT_END_TIMEZONE, zone)
                put(CalendarContract.Events.HAS_ALARM, 0)
                put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
                location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            }
            val uri = appContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: throw IllegalStateException("系统没有返回新日程的地址")
            Log.i(TAG, "calendar event created: $uri (calendar=$calendarId, zone=$zone)")
            ToolExecution(
                success = true,
                message = "已写入日历：$title",
                kind = ToolKind.CALENDAR_WRITE,
                data = ToolData.CalendarEvent(
                    eventId = uri.lastPathSegment?.toLongOrNull() ?: -1L,
                    title = title,
                    startMillis = start,
                    endMillis = end,
                ),
            )
        } catch (error: SecurityException) {
            Log.e(TAG, "calendar write denied", error)
            ToolExecution(
                success = false,
                message = "写入日历被系统拒绝了，请在设置里授权日历写入",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "去设置里允许写日历，再试一次",
            )
        } catch (error: IllegalArgumentException) {
            // 参数被拒：日历只读、时区不认识、时间不合法都会走到这里。
            Log.e(TAG, "calendar write rejected: ${error.message}", error)
            ToolExecution(
                success = false,
                message = "系统日历不接受这次写入：${error.message?.take(80) ?: "参数不合法"}",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "在系统日历里确认那个日历是可写的，再试一次",
            )
        } catch (error: Exception) {
            Log.e(TAG, "calendar write failed", error)
            ToolExecution(
                success = false,
                message = error.message?.takeIf { it.isNotBlank() } ?: "写入日历失败",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "再试一次；还是不行的话，去系统日历里手动加",
            )
        }
    }

    override suspend fun upcomingEvents(
        fromMillis: Long,
        toMillis: Long,
        limit: Int,
    ): List<CalendarUpcoming> {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val events = mutableListOf<CalendarUpcoming>()
        return try {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(fromMillis.toString())
                .appendPath(toMillis.toString())
                .build()
            appContext.contentResolver.query(
                uri,
                projection,
                "(${CalendarContract.Instances.STATUS} IS NULL OR ${CalendarContract.Instances.STATUS} != ${CalendarContract.Events.STATUS_CANCELED})",
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIndex = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIndex = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val locationIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val now = System.currentTimeMillis()
                while (cursor.moveToNext() && events.size < limit) {
                    val begin = if (beginIndex >= 0) cursor.getLong(beginIndex) else continue
                    val eventId = if (idIndex >= 0) cursor.getLong(idIndex).toString() else begin.toString()
                    val title = if (titleIndex >= 0) cursor.getString(titleIndex)?.trim() else null
                    if (title.isNullOrEmpty()) continue
                    val location = if (locationIndex >= 0) cursor.getString(locationIndex)?.trim() else null
                    events += CalendarUpcoming(
                        eventId = eventId,
                        title = title.take(60),
                        startAt = begin,
                        location = location?.take(60)?.takeIf { it.isNotEmpty() },
                        minutesUntilStart = ((begin - now) / 60_000L).toInt(),
                    )
                }
            }
            events
        } catch (error: Exception) {
            Log.e(TAG, "upcomingEvents failed", error)
            events
        }
    }

    /**
     * 找一个能写的日历。
     *
     * 两遍扫：先找"可见且可写"，再找"可写就行"。
     * 有些 ROM 会把账户日历默认设成不可见，只按可见筛会得出"没有日历"的错误结论，
     * 然后用户明明看到系统日历里有东西，却怎么也写不进去。
     */
    private fun findWritableCalendar(): Long? =
        queryWritableCalendar(requireVisible = true) ?: queryWritableCalendar(requireVisible = false)

    private fun queryWritableCalendar(requireVisible: Boolean): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        // 主日历优先，其次可见的，最后按 id 稳定排序。
        val order = "${CalendarContract.Calendars.IS_PRIMARY} DESC, " +
            "${CalendarContract.Calendars.VISIBLE} DESC, ${CalendarContract.Calendars._ID} ASC"
        var seen = 0
        return runCatching {
            appContext.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                null,
                null,
                order,
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val accessIndex = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
                val visibleIndex = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)
                while (cursor.moveToNext()) {
                    seen++
                    val visible = visibleIndex < 0 || cursor.getInt(visibleIndex) != 0
                    if (requireVisible && !visible) continue
                    val access = cursor.getInt(accessIndex)
                    if (access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                        return@use cursor.getLong(idIndex)
                    }
                }
                null
            }
        }.getOrNull().also { found ->
            if (found == null) Log.w(TAG, "no writable calendar (visible=$requireVisible), scanned=$seen")
        }
    }

    /**
     * 时区归一化。
     *
     * 日历提供方只认 `java.util.TimeZone` 能解析的 ID；一个解析不出来（落回 GMT）
     * 又不是 GMT 系列的字符串，会让 insert 直接抛 IllegalArgumentException。
     */
    private fun normalizeTimeZone(raw: String): String {
        val id = raw.trim()
        if (id.isNotEmpty()) {
            val resolved = runCatching { java.util.TimeZone.getTimeZone(id).id }.getOrNull()
            if (resolved != null) {
                val isGmtFamily = id.startsWith("GMT") || id.startsWith("UTC")
                if (resolved == id || resolved != "GMT" || isGmtFamily) return resolved
            }
        }
        return java.util.TimeZone.getDefault()?.id ?: "Asia/Shanghai"
    }

    /** 兜底：把新建日程这件事交给系统日历应用，让用户自己选账户并保存。 */
    private fun openSystemCalendarInsert(
        title: String,
        startMillis: Long,
        endMillis: Long,
        zone: String,
        location: String?,
    ): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            .putExtra(CalendarContract.Events.EVENT_TIMEZONE, zone)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        location?.let { intent.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
        appContext.startActivity(intent)
        true
    }.getOrElse { error ->
        Log.w(TAG, "cannot open system calendar insert", error)
        false
    }

    override suspend fun lifeObservations(): ToolExecution {
        if (featureToggleRepository?.toggles?.value?.observation != true) {
            return ToolExecution(
                success = false,
                message = "生活观察还没有打开，去设置里打开后才能看",
                kind = ToolKind.INSIGHT,
                nextStep = "在设置 → 进阶能力里打开「生活观察」",
            )
        }
        val usage = runCatching { usageStatsSource?.snapshot(7) }.getOrNull()
        val digest = runCatching { notificationDigestSource?.today() }.getOrNull()
        if (usage?.available != true && digest == null) {
            return ToolExecution(
                success = false,
                message = "现在读不到使用情况：可能还没允许使用情况访问",
                kind = ToolKind.INSIGHT,
                nextStep = "在设置 → 系统能力里允许「使用情况访问」",
            )
        }
        val observations = ObservationEngine.observe(usage, digest)
        return ToolExecution(
            success = true,
            message = ObservationEngine.render(observations),
            kind = ToolKind.INSIGHT,
        )
    }

    override suspend fun notificationDigest(): ToolExecution {
        if (featureToggleRepository?.toggles?.value?.notificationDigest != true) {
            return ToolExecution(
                success = false,
                message = "通知摘要还没有打开，去设置里打开后才能看",
                kind = ToolKind.NOTIFICATION,
                nextStep = "在设置 → 进阶能力里打开「通知摘要」",
            )
        }
        val digest = runCatching { notificationDigestSource?.today() }.getOrNull()
            ?: return ToolExecution(
                success = false,
                message = "现在读不到通知：可能还没允许通知读取",
                kind = ToolKind.NOTIFICATION,
                nextStep = "在设置 → 系统能力里允许「通知读取」",
            )
        return ToolExecution(
            success = true,
            message = NotificationDigestBuilder.render(digest),
            kind = ToolKind.NOTIFICATION,
        )
    }

    private companion object {
        const val TAG = "MemiCalendar"
        const val MAX_DISPLAY_EVENTS = 5
        const val MAX_SCANNED_EVENTS = 50
        const val MAX_TITLE_CHARS = 30
        const val SINGLE_DAY_WINDOW_MS = 27L * 60 * 60 * 1000

        /** 系统日历要求结束晚于开始，太短的日程一律补到 15 分钟。 */
        const val MIN_EVENT_DURATION_MS = 15L * 60 * 1000
        const val MAX_EVENT_TITLE_CHARS = 80
    }
}
