package com.memi.debugbridge

import com.memi.agent.goal.GoalSanitizer
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalStatus
import com.memi.domain.repository.GoalRepository
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun goalCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "goals.list",
        summary = "列出目标账本（含已归档）",
    ) { context, _ ->
        val goals = context.koin.get<GoalRepository>().all()
        buildJsonObject {
            putJsonArray("goals") {
                goals.forEach { goal ->
                    add(debugJson.encodeToJsonElement(Goal.serializer(), goal))
                }
            }
        }
    },

    DebugCommandSpec(
        name = "goals.sanitize",
        summary = "把历史里由计时器请求误生成的目标归档",
    ) { context, _ ->
        val cleaned = context.koin.get<GoalSanitizer>().sweep()
        buildJsonObject { put("cleaned", cleaned) }
    },

    DebugCommandSpec(
        name = "goals.setStatus",
        summary = "改目标状态（OPEN/DONE/CANCELLED），用于恢复误归档",
        args = listOf(
            DebugArgSpec("id", "string", required = true),
            DebugArgSpec("status", "string", required = true),
        ),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val status = args.stringArg("status")
            ?.uppercase()
            ?.let { runCatching { GoalStatus.valueOf(it) }.getOrNull() }
            ?: throw DebugCommandException(
                "BAD_REQUEST",
                "status 必须是 OPEN/DONE/CANCELLED",
                httpStatus = 400,
            )
        context.koin.get<GoalRepository>().setStatus(
            id = id,
            status = status,
            completedAt = if (status == GoalStatus.DONE) System.currentTimeMillis() else null,
        )
        buildJsonObject {
            put("id", id)
            put("status", status.name)
        }
    },
)
