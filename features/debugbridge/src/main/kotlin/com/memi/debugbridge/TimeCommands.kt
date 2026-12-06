package com.memi.debugbridge

import com.memi.domain.model.TimeProvider
import com.memi.platform.MutableTimeProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun timeCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "time.set",
        summary = "设置假时钟：fixed / offset / system",
        args = listOf(
            DebugArgSpec("mode", "string", description = "fixed / offset / system"),
            DebugArgSpec("atMs", "long", description = "fixed 模式的毫秒时间戳"),
            DebugArgSpec("offsetMs", "long", description = "offset 模式的偏移"),
        ),
    ) { context, args ->
        val provider = mutableClock(context)
        val mode = args.stringArg("mode")
            ?: when {
                args.longArg("offsetMs") != null -> "offset"
                else -> "fixed"
            }
        when (mode) {
            "fixed" -> {
                val at = args.longArg("atMs")
                    ?: throw DebugCommandException("BAD_REQUEST", "fixed 模式需要 atMs", httpStatus = 400)
                provider.setFixed(at)
            }
            "offset" -> {
                val offset = args.longArg("offsetMs")
                    ?: throw DebugCommandException("BAD_REQUEST", "offset 模式需要 offsetMs", httpStatus = 400)
                provider.setOffset(offset)
            }
            "system", "reset" -> provider.reset()
            else -> throw DebugCommandException(
                code = "BAD_REQUEST",
                message = "未知时钟模式：$mode",
                httpStatus = 400,
            )
        }
        clockJson(provider)
    },

    DebugCommandSpec(
        name = "time.advance",
        summary = "把假时钟往前/往后拨",
        args = listOf(DebugArgSpec("byMs", "long", required = true)),
    ) { context, args ->
        val provider = mutableClock(context)
        val by = args.longArg("byMs")
            ?: throw DebugCommandException("BAD_REQUEST", "byMs 不能为空", httpStatus = 400)
        provider.advance(by)
        clockJson(provider)
    },

    DebugCommandSpec(
        name = "time.reset",
        summary = "恢复系统时间",
    ) { context, _ ->
        val provider = mutableClock(context)
        provider.reset()
        clockJson(provider)
    },
)

private fun mutableClock(context: DebugContext): MutableTimeProvider {
    val provider = context.koin.get<TimeProvider>()
    return provider as? MutableTimeProvider
        ?: throw DebugCommandException(
            code = "INTERNAL",
            message = "TimeProvider 不是 MutableTimeProvider",
        )
}

internal fun clockJson(provider: MutableTimeProvider): JsonElement = buildJsonObject {
    put("mode", provider.mode())
    provider.fixedAtMillis()?.let { put("fixedAt", it) }
    put("offsetMs", provider.offsetMillis())
    put("now", provider.nowMillis())
}
