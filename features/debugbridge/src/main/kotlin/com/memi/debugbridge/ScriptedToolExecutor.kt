package com.memi.debugbridge

import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.PendingTimer
import com.memi.domain.repository.TimerRepository
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.CalendarRange
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal enum class ToolMode {
    REAL,
    SCRIPTED,
    ;

    val label: String get() = name.lowercase()

    companion object {
        fun parse(raw: String?): ToolMode? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

internal data class ScriptedCalendarCreate(
    val success: Boolean = true,
    val message: String? = null,
    val eventId: Long = 9_001L,
)

/**
 * 工具执行器的脚本模式：日历读写、倒计时都不落到系统，只记录调用并返回脚本结果。
 * 测试主动引擎、HITL 卡片时不污染真实日历/闹钟。
 */
internal class ScriptedToolExecutor(
    private val real: AssistantToolExecutor,
    private val controller: ScriptedToolController,
    private val timerRepository: TimerRepository? = null,
) : AssistantToolExecutor {

    override suspend fun setTimer(minutes: Int, label: String?): ToolExecution =
        setTimerAt(controller.now() + minutes * 60_000L, label)

    override suspend fun setTimerAt(triggerAt: Long, label: String?): ToolExecution {
        if (controller.mode == ToolMode.REAL) return real.setTimerAt(triggerAt, label)
        val now = controller.now()
        if (triggerAt <= now) {
            return ToolExecution(
                success = false,
                message = "（脚本）这个时间已经过了",
                kind = ToolKind.TIMER,
            )
        }
        val minutes = ((triggerAt - now + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        val notificationId = (triggerAt % 1_000_000L).toInt()
        // 脚本模式仍然写 PendingTimer，让 timers.list / 卡片取消看到一致的状态；
        // 但不排系统 AlarmManager，也不会真的响。
        runCatching {
            timerRepository?.save(
                PendingTimer(
                    notificationId = notificationId,
                    triggerAt = triggerAt,
                    minutes = minutes,
                    label = label,
                    createdAt = now,
                ),
            )
        }
        controller.record(
            tool = "timer.set",
            args = buildJsonObject {
                put("triggerAt", triggerAt)
                put("minutes", minutes)
                label?.let { put("label", it) }
            },
        )
        return ToolExecution(
            success = true,
            message = "（脚本）$minutes 分钟后提醒你${label?.let { "：$it" } ?: ""}",
            kind = ToolKind.TIMER,
            data = ToolData.Timer(
                triggerAt = triggerAt,
                notificationId = notificationId,
                minutes = minutes,
                label = label,
            ),
        )
    }

    override suspend fun queryCalendar(range: CalendarRange): ToolExecution {
        if (controller.mode == ToolMode.REAL) return real.queryCalendar(range)
        controller.record(
            tool = "calendar.query",
            args = buildJsonObject {
                put("startMillis", range.startMillis)
                put("endMillis", range.endMillis)
                put("label", range.label)
            },
        )
        val items = controller.events()
        return ToolExecution(
            success = true,
            message = "（脚本）查到 ${items.size} 条日程",
            kind = ToolKind.CALENDAR_QUERY,
            data = ToolData.CalendarQuery(count = items.size, items = items),
        )
    }

    override suspend fun createCalendarEvent(draft: CalendarEventDraft): ToolExecution {
        if (controller.mode == ToolMode.REAL) return real.createCalendarEvent(draft)
        controller.record(
            tool = "calendar.write",
            args = buildJsonObject {
                put("title", draft.title)
                put("startMillis", draft.startMillis)
                put("endMillis", draft.endMillis)
                put("timezone", draft.timezone)
                draft.location?.let { put("location", it) }
            },
        )
        val scripted = controller.createResult()
        if (!scripted.success) {
            return ToolExecution(
                success = false,
                message = scripted.message ?: "（脚本）日历没写成",
                kind = ToolKind.CALENDAR_WRITE,
                nextStep = "改一下脚本的 createResult 再试",
            )
        }
        return ToolExecution(
            success = true,
            message = scripted.message ?: "（脚本）写进日历了",
            kind = ToolKind.CALENDAR_WRITE,
            data = ToolData.CalendarEvent(
                eventId = scripted.eventId,
                title = draft.title,
                startMillis = draft.startMillis,
                endMillis = draft.endMillis,
            ),
        )
    }

    override suspend fun cancelTimer(notificationId: Int): Boolean {
        if (controller.mode == ToolMode.REAL) return real.cancelTimer(notificationId)
        runCatching { timerRepository?.remove(notificationId) }
        controller.record(
            tool = "timer.cancel",
            args = buildJsonObject { put("notificationId", notificationId) },
        )
        return true
    }

    override suspend fun upcomingEvents(
        fromMillis: Long,
        toMillis: Long,
        limit: Int,
    ): List<CalendarUpcoming> {
        if (controller.mode == ToolMode.REAL) return real.upcomingEvents(fromMillis, toMillis, limit)
        controller.record(
            tool = "calendar.upcoming",
            args = buildJsonObject {
                put("fromMillis", fromMillis)
                put("toMillis", toMillis)
                put("limit", limit)
            },
        )
        return controller.events()
    }
}

internal class ScriptedToolController(
    testMode: Boolean,
    private val time: TimeProvider,
) {
    @Volatile
    var mode: ToolMode = if (testMode) ToolMode.SCRIPTED else ToolMode.REAL
        private set

    /** 安装器成功覆盖 Koin 后置 true。 */
    @Volatile
    var installed: Boolean = false

    private val lock = Any()
    private var calendarEvents: List<CalendarUpcoming> = emptyList()
    private var createState: ScriptedCalendarCreate = ScriptedCalendarCreate()
    private val calls = mutableListOf<JsonObject>()

    fun now(): Long = time.nowMillis()

    fun switchTo(next: ToolMode) {
        mode = next
    }

    fun setCalendar(events: List<CalendarUpcoming>, create: ScriptedCalendarCreate) {
        synchronized(lock) {
            calendarEvents = events
            createState = create
        }
    }

    fun events(): List<CalendarUpcoming> = synchronized(lock) { calendarEvents }

    fun createResult(): ScriptedCalendarCreate = synchronized(lock) { createState }

    fun record(tool: String, args: JsonObject) {
        synchronized(lock) {
            calls += buildJsonObject {
                put("at", time.nowMillis())
                put("tool", tool)
                put("args", args)
            }
            if (calls.size > MAX_CALLS) calls.removeAt(0)
        }
    }

    fun stateJson(): JsonObject = synchronized(lock) {
        buildJsonObject {
            put("mode", mode.label)
            put("installed", installed)
            put("calendarEvents", calendarEvents.size)
            put("calls", calls.size)
            putJsonObject("createResult") {
                put("success", createState.success)
                put("eventId", createState.eventId)
                createState.message?.let { put("message", it) }
            }
        }
    }

    fun callsJson(limit: Int): JsonObject = synchronized(lock) {
        buildJsonObject {
            put("mode", mode.label)
            put("installed", installed)
            putJsonArray("calls") {
                calls.takeLast(limit.coerceIn(1, 200)).forEach { add(it) }
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            calendarEvents = emptyList()
            createState = ScriptedCalendarCreate()
            calls.clear()
        }
    }

    private companion object {
        const val MAX_CALLS = 100
    }
}
