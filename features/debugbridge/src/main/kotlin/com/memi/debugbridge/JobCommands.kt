package com.memi.debugbridge

import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun jobCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "jobs.list",
        summary = "列出最近的任务",
    ) { context, _ ->
        buildJsonObject {
            putJsonArray("jobs") {
                context.jobs.list().forEach { job ->
                    add(
                        buildJsonObject {
                            put("jobId", job.id)
                            put("command", job.command)
                            put("status", job.currentStatus)
                            put("createdAt", job.createdAt)
                        },
                    )
                }
            }
        }
    },
)
