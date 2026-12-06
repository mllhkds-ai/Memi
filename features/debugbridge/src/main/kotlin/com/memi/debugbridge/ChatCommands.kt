package com.memi.debugbridge

import com.memi.domain.agent.AgentEvent
import com.memi.domain.agent.AgentFacade
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.repository.ConversationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun chatCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "chat.send",
        summary = "发送一条用户消息，返回可轮询的 job",
        args = listOf(
            DebugArgSpec("text", "string", required = true, description = "用户消息"),
            DebugArgSpec("sessionId", "string", description = "默认最新会话；没有则创建"),
        ),
    ) { context, args -> chatSend(context, args) },

    DebugCommandSpec(
        name = "chat.cancel",
        summary = "取消正在跑的 chat.send",
        args = listOf(DebugArgSpec("jobId", "string", required = true)),
    ) { context, args ->
        val jobId = args.stringArg("jobId")
            ?: throw DebugCommandException("BAD_REQUEST", "jobId 不能为空", httpStatus = 400)
        val job = context.jobs.get(jobId)
            ?: throw DebugCommandException("NOT_FOUND", "job 不存在：$jobId", httpStatus = 404)
        job.requestCancel()
        buildJsonObject {
            put("jobId", jobId)
            put("cancelled", true)
        }
    },

    DebugCommandSpec(
        name = "chat.consolidate",
        summary = "对会话做一次轻量巩固（摘要 + 候选记忆）",
        args = listOf(DebugArgSpec("sessionId", "string", description = "默认最新会话")),
    ) { context, args -> consolidate(context, args) },

    DebugCommandSpec(
        name = "sessions.list",
        summary = "列出会话",
    ) { context, _ ->
        val sessions = context.koin.get<ConversationRepository>().allSessions()
        buildJsonObject {
            putJsonArray("sessions") {
                sessions.forEach { add(it.toJson()) }
            }
        }
    },

    DebugCommandSpec(
        name = "sessions.create",
        summary = "新建一个会话",
        args = listOf(DebugArgSpec("title", "string")),
    ) { context, args ->
        val title = args.stringArg("title") ?: "调试会话"
        val session = context.koin.get<ConversationRepository>()
            .createSession(title, System.currentTimeMillis())
        buildJsonObject {
            put("session", session.toJson())
        }
    },
)

private suspend fun chatSend(context: DebugContext, args: JsonObject): JsonObject {
    val text = args.stringArg("text")
        ?: throw DebugCommandException("BAD_REQUEST", "text 不能为空", httpStatus = 400)
    val repository = context.koin.get<ConversationRepository>()
    val sessionId = resolveSession(repository, args)
    val job = context.jobs.create("chat.send")
    val startedNanos = System.nanoTime()
    val coroutine = context.scope.launch {
        var turnId: String? = null
        var recalledCount = 0
        var usedLocalFallback = false
        var failure: String? = null
        val messages = mutableListOf<ChatMessage>()
        try {
            context.koin.get<AgentFacade>().respond(sessionId, text).collect { event ->
                val offsetMs = (System.nanoTime() - startedNanos) / 1_000_000
                when (event) {
                    is AgentEvent.PhaseChanged -> job.append(
                        type = "phase_changed",
                        fields = buildJsonObject { put("phase", event.phase.name) },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.SkillActivated -> job.append(
                        type = "skill_activated",
                        fields = buildJsonObject {
                            put("skillId", event.skillId)
                            put("skillName", event.skillName)
                        },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.MemoryRecalled -> job.append(
                        type = "memory_recalled",
                        fields = buildJsonObject { put("count", event.count) },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.TurnStarted -> {
                        turnId = event.turnId
                        job.append(
                            type = "turn_started",
                            fields = buildJsonObject {
                                put("turnId", event.turnId)
                                put("plannedBubbles", event.plannedBubbles)
                            },
                            offsetMs = offsetMs,
                        )
                    }
                    is AgentEvent.BubbleStarted -> job.append(
                        type = "bubble_started",
                        fields = buildJsonObject {
                            put("turnId", event.turnId)
                            put("index", event.index)
                        },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.Delta -> job.append(
                        type = "delta",
                        fields = buildJsonObject {
                            put("turnId", event.turnId)
                            put("index", event.index)
                            put("text", event.text)
                        },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.BubbleCommitted -> {
                        messages += event.message
                        job.append(
                            type = "bubble_committed",
                            fields = buildJsonObject { put("message", event.message.toJson()) },
                            offsetMs = offsetMs,
                        )
                    }
                    is AgentEvent.StickerCommitted -> {
                        messages += event.message
                        job.append(
                            type = "sticker_committed",
                            fields = buildJsonObject { put("message", event.message.toJson()) },
                            offsetMs = offsetMs,
                        )
                    }
                    is AgentEvent.ActionCardCommitted -> {
                        messages += event.message
                        job.append(
                            type = "action_card_committed",
                            fields = buildJsonObject { put("message", event.message.toJson()) },
                            offsetMs = offsetMs,
                        )
                    }
                    is AgentEvent.ConfirmationRequired -> job.append(
                        type = "confirmation_required",
                        fields = buildJsonObject {
                            put("draft", event.draft.toJson())
                            put("prompt", event.prompt)
                            event.cardMessageId?.let { put("cardMessageId", it) }
                        },
                        offsetMs = offsetMs,
                    )
                    is AgentEvent.TurnCompleted -> {
                        recalledCount = event.recalledCount
                        usedLocalFallback = event.usedLocalFallback
                        job.append(
                            type = "turn_completed",
                            fields = buildJsonObject {
                                put("turnId", event.turnId)
                                put("recalledCount", event.recalledCount)
                                put("usedLocalFallback", event.usedLocalFallback)
                            },
                            offsetMs = offsetMs,
                        )
                    }
                    is AgentEvent.Failed -> {
                        failure = event.reason
                        job.append(
                            type = "failed",
                            fields = buildJsonObject { put("reason", event.reason) },
                            offsetMs = offsetMs,
                        )
                    }
                }
            }
            job.complete(
                buildJsonObject {
                    turnId?.let { put("turnId", it) }
                    put("recalledCount", recalledCount)
                    put("usedLocalFallback", usedLocalFallback)
                    put("failed", failure != null)
                    failure?.let { put("reason", it) }
                    putJsonArray("messages") {
                        messages.forEach { add(it.toJson()) }
                    }
                },
            )
        } catch (error: CancellationException) {
            job.cancelled()
            throw error
        } catch (error: Exception) {
            job.fail(
                buildJsonObject {
                    put("code", "INTERNAL")
                    put("message", error.message ?: error::class.simpleName.orEmpty())
                },
            )
        }
    }
    job.attachCancel { coroutine.cancel() }
    return buildJsonObject {
        put("jobId", job.id)
        put("sessionId", sessionId)
    }
}

private suspend fun consolidate(context: DebugContext, args: JsonObject): JsonObject {
    val repository = context.koin.get<ConversationRepository>()
    val sessionId = resolveSession(repository, args)
    val job = context.jobs.create("chat.consolidate")
    val coroutine = context.scope.launch {
        try {
            val outcome = context.koin.get<AgentFacade>().consolidate(sessionId)
            job.complete(
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("createdMemories", outcome.createdMemories)
                    put("summarizedMessages", outcome.summarizedMessages)
                    put("reinforcedMemories", outcome.reinforcedMemories)
                    put("digestUpdated", outcome.digestUpdated)
                    outcome.summary?.let { put("summary", it) }
                    outcome.nickname?.let { put("nickname", it) }
                },
            )
        } catch (error: CancellationException) {
            job.cancelled()
            throw error
        } catch (error: Exception) {
            job.fail(
                buildJsonObject {
                    put("code", "INTERNAL")
                    put("message", error.message ?: error::class.simpleName.orEmpty())
                },
            )
        }
    }
    job.attachCancel { coroutine.cancel() }
    return buildJsonObject {
        put("jobId", job.id)
        put("sessionId", sessionId)
    }
}

private suspend fun resolveSession(
    repository: ConversationRepository,
    args: JsonObject,
): String {
    args.stringArg("sessionId")?.let { return it }
    repository.latestSession()?.let { return it.id }
    return repository.createSession("调试会话", System.currentTimeMillis()).id
}

private fun ChatMessage.toJson(): JsonObject =
    debugJson.encodeToJsonElement(ChatMessage.serializer(), this) as JsonObject

private fun ChatSession.toJson(): JsonObject =
    debugJson.encodeToJsonElement(ChatSession.serializer(), this) as JsonObject

private fun com.memi.domain.tool.CalendarEventDraft.toJson(): JsonObject =
    debugJson.encodeToJsonElement(
        com.memi.domain.tool.CalendarEventDraft.serializer(),
        this,
    ) as JsonObject
