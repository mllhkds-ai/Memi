package com.memi.debugbridge

import com.memi.domain.model.CalendarUpcoming
import com.memi.domain.model.TimeProvider
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.domain.tool.CalendarEventDraft
import com.memi.domain.tool.CalendarRange
import com.memi.domain.tool.ToolData
import com.memi.domain.tool.ToolExecution
import com.memi.domain.tool.ToolKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScriptedToolExecutorTest {

    private val time = object : TimeProvider {
        override fun nowMillis(): Long = 1_700_000_000_000L
    }

    private val real = object : AssistantToolExecutor {
        override suspend fun setTimer(minutes: Int, label: String?): ToolExecution =
            ToolExecution(false, "real timer should not be called", ToolKind.TIMER)

        override suspend fun queryCalendar(range: CalendarRange): ToolExecution =
            ToolExecution(false, "real calendar should not be called", ToolKind.CALENDAR_QUERY)

        override suspend fun createCalendarEvent(draft: CalendarEventDraft): ToolExecution =
            ToolExecution(false, "real calendar should not be called", ToolKind.CALENDAR_WRITE)

        override suspend fun cancelTimer(notificationId: Int): Boolean = false

        override suspend fun upcomingEvents(
            fromMillis: Long,
            toMillis: Long,
            limit: Int,
        ): List<CalendarUpcoming> = emptyList()
    }

    @Test
    fun `scripted timer and calendar never touch the real executor`() = runTest {
        val controller = ScriptedToolController(testMode = true, time = time)
        val executor = ScriptedToolExecutor(real, controller)
        val event = CalendarUpcoming(
            eventId = "evt-1",
            title = "牙医",
            startAt = time.nowMillis() + 10 * 60_000L,
            minutesUntilStart = 10,
        )
        controller.setCalendar(
            events = listOf(event),
            create = ScriptedCalendarCreate(success = true, message = "脚本写好了", eventId = 42L),
        )

        val timer = executor.setTimer(5, "喝水")
        assertTrue(timer.success)
        val timerData = timer.data as ToolData.Timer
        assertEquals(5, timerData.minutes)
        assertEquals("喝水", timerData.label)

        val upcoming = executor.upcomingEvents(
            time.nowMillis(),
            time.nowMillis() + 3_600_000L,
        )
        assertEquals(listOf(event), upcoming)

        val created = executor.createCalendarEvent(
            CalendarEventDraft(
                title = "牙医",
                startMillis = event.startAt,
                endMillis = event.startAt + 30 * 60_000L,
                timezone = "Asia/Shanghai",
            ),
        )
        assertTrue(created.success)
        assertEquals(42L, (created.data as ToolData.CalendarEvent).eventId)
        assertEquals(3, (controller.callsJson(10)["calls"] as kotlinx.serialization.json.JsonArray).size)
    }

    @Test
    fun `real mode delegates`() = runTest {
        val controller = ScriptedToolController(testMode = false, time = time)
        val executor = ScriptedToolExecutor(real, controller)
        val result = executor.setTimer(1, "real")
        assertTrue(!result.success)
        assertEquals("real timer should not be called", result.message)
    }
}
