package com.memi.debugbridge

import com.memi.domain.model.CalendarUpcoming
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.booleanOrNull

internal fun toolCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "tools.mode",
        summary = "切换工具执行器：real / scripted",
        args = listOf(DebugArgSpec("mode", "string", required = true)),
    ) { context, args ->
        val mode = ToolMode.parse(args.stringArg("mode"))
            ?: throw DebugCommandException(
                "BAD_REQUEST",
                "mode 必须是 real 或 scripted",
                httpStatus = 400,
            )
        context.tools.switchTo(mode)
        context.tools.stateJson()
    },

    DebugCommandSpec(
        name = "tools.mockCalendar",
        summary = "配置脚本日历事件与写入结果",
        args = listOf(
            DebugArgSpec("events", "array", description = "upcomingEvents 返回的事件"),
            DebugArgSpec("createResult", "object", description = "createCalendarEvent 的返回"),
        ),
    ) { context, args ->
        val events = parseEvents(args["events"] as? JsonArray)
        val create = parseCreate(args["createResult"] as? JsonObject)
        context.tools.setCalendar(events, create)
        context.tools.stateJson()
    },

    DebugCommandSpec(
        name = "tools.calls",
        summary = "查看脚本工具调用",
        args = listOf(DebugArgSpec("limit", "int", description = "默认 50")),
    ) { context, args ->
        context.tools.callsJson(args.intArg("limit") ?: 50)
    },

    DebugCommandSpec(
        name = "tools.state",
        summary = "当前工具模式与脚本状态",
    ) { context, _ -> context.tools.stateJson() },

    DebugCommandSpec(
        name = "tools.reset",
        summary = "清空脚本日历与调用记录",
    ) { context, _ ->
        context.tools.reset()
        context.tools.stateJson()
    },
)

private fun parseEvents(array: JsonArray?): List<CalendarUpcoming> = array.orEmpty()
    .mapNotNull { element -> (element as? JsonObject)?.toUpcoming() }

private fun JsonObject.toUpcoming(): CalendarUpcoming? {
    val title = (this["title"] as? JsonPrimitive)?.contentOrNull?.trim()
        ?.takeIf { it.isNotEmpty() } ?: return null
    val startAt = (this["startAt"] as? JsonPrimitive)?.longOrNull ?: return null
    val eventId = (this["eventId"] as? JsonPrimitive)?.contentOrNull?.trim()
        ?.takeIf { it.isNotEmpty() } ?: "evt-$startAt"
    val minutes = (this["minutesUntilStart"] as? JsonPrimitive)?.intOrNull ?: 0
    val location = (this["location"] as? JsonPrimitive)?.contentOrNull
    return CalendarUpcoming(
        eventId = eventId,
        title = title,
        startAt = startAt,
        location = location,
        minutesUntilStart = minutes,
    )
}

private fun parseCreate(obj: JsonObject?): ScriptedCalendarCreate {
    if (obj == null) return ScriptedCalendarCreate()
    return ScriptedCalendarCreate(
        success = (obj["success"] as? JsonPrimitive)?.booleanOrNull ?: true,
        message = (obj["message"] as? JsonPrimitive)?.contentOrNull,
        eventId = (obj["eventId"] as? JsonPrimitive)?.longOrNull ?: 9_001L,
    )
}
