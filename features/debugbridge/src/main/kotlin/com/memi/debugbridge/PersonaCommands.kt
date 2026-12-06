package com.memi.debugbridge

import com.memi.agent.persona.PersonaGrowthEngine
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun personaCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "persona.get",
        summary = "人格、动态状态、成长与历史",
        args = listOf(DebugArgSpec("history", "int", description = "默认 20")),
    ) { context, args ->
        val repository = context.koin.get<PersonaRepository>()
        val core = repository.core()
        val state = repository.state()
        val growth = repository.growth()
        val historyLimit = (args.intArg("history") ?: 20).coerceIn(0, 100)
        buildJsonObject {
            put("core", encode(PersonaCore.serializer(), core))
            put("state", encode(DynamicState.serializer(), state))
            put("growth", encode(PersonaGrowth.serializer(), growth))
            putJsonArray("history") {
                repository.growthHistory(historyLimit).forEach { record ->
                    add(
                        buildJsonObject {
                            put("version", record.version)
                            put("reason", record.reason)
                            put("createdAt", record.createdAt)
                            put("growth", encode(PersonaGrowth.serializer(), record.growth))
                        },
                    )
                }
            }
        }
    },

    DebugCommandSpec(
        name = "persona.set",
        summary = "改人格名/头像/心情/亲密度/成长阶段",
        args = listOf(
            DebugArgSpec("name", "string"),
            DebugArgSpec("avatarId", "string"),
            DebugArgSpec("mood", "string"),
            DebugArgSpec("intimacy", "int"),
            DebugArgSpec("growthStage", "string"),
            DebugArgSpec("core", "object", description = "完整 PersonaCore JSON（可选）"),
        ),
    ) { context, args -> personaSet(context, args) },

    DebugCommandSpec(
        name = "growth.evaluate",
        summary = "跑一次成长评估",
    ) { context, _ -> growthEvaluate(context) },
)

private suspend fun personaSet(context: DebugContext, args: JsonObject): JsonObject {
    val repository = context.koin.get<PersonaRepository>()
    val currentCore = repository.core()
    val currentState = repository.state()
    val fullCore = args["core"] as? JsonObject
    val core = if (fullCore != null) {
        debugJson.decodeFromJsonElement(PersonaCore.serializer(), fullCore)
    } else {
        currentCore.copy(
            name = args.stringArg("name") ?: currentCore.name,
            avatarId = args.stringArg("avatarId") ?: currentCore.avatarId,
        )
    }
    val mood = args.stringArg("mood")?.uppercase()
        ?.let { runCatching { Mood.valueOf(it) }.getOrNull() }
    val stage = args.stringArg("growthStage")?.uppercase()
        ?.let { runCatching { GrowthStage.valueOf(it) }.getOrNull() }
    val state = currentState.copy(
        mood = mood ?: currentState.mood,
        intimacy = (args.intArg("intimacy") ?: currentState.intimacy).coerceIn(0, 100),
        growthStage = stage ?: currentState.growthStage,
    )
    repository.saveCore(core)
    repository.saveState(state)
    return buildJsonObject {
        put("core", encode(PersonaCore.serializer(), core))
        put("state", encode(DynamicState.serializer(), state))
        put("growth", encode(PersonaGrowth.serializer(), repository.growth()))
    }
}

private suspend fun growthEvaluate(context: DebugContext): JsonObject {
    val persona = context.koin.get<PersonaRepository>()
    val state = persona.state()
    val now = context.koin.get<TimeProvider>().nowMillis()
    val memoryCount = context.koin.get<MemoryRepository>().all()
        .count { it.status == MemoryStatus.ACTIVE }
    val days = if (state.firstInteractionAt <= 0L) {
        1
    } else {
        ((now - state.firstInteractionAt) / DAY_MILLIS + 1).toInt().coerceAtLeast(1)
    }
    val outcome = context.koin.get<PersonaGrowthEngine>()
        .evaluate(state = state, memoryCount = memoryCount, now = now, daysTogether = days)
    return buildJsonObject {
        put("evaluated", outcome != null)
        put("daysTogether", days)
        put("memoryCount", memoryCount)
        if (outcome != null) {
            put("promoted", outcome.promoted)
            put("reason", outcome.reason)
            put("growth", encode(PersonaGrowth.serializer(), outcome.growth))
        }
    }
}

private const val DAY_MILLIS = 24L * 60 * 60 * 1000

private fun <T> encode(
    serializer: kotlinx.serialization.KSerializer<T>,
    value: T,
): kotlinx.serialization.json.JsonElement =
    debugJson.encodeToJsonElement(serializer, value)
