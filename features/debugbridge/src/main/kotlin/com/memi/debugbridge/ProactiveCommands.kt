package com.memi.debugbridge

import com.memi.agent.goal.GoalDueParser
import com.memi.agent.proactive.ProactiveEngine
import com.memi.agent.recollection.RecollectionWriter
import com.memi.domain.agent.AgentFacade
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalSource
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.Ids
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.ProactiveSuggestion
import com.memi.domain.model.Recollection
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.TimerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun proactiveCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "intentions.list",
        summary = "列出偏好/惯例画像",
    ) { context, _ ->
        val items = context.koin.get<IntentionRepository>().all()
        buildJsonObject {
            putJsonArray("intentions") {
                items.forEach { add(encode(IntentionProfile.serializer(), it)) }
            }
        }
    },

    DebugCommandSpec(
        name = "intentions.seed",
        summary = "写入画像",
        args = listOf(DebugArgSpec("items", "array", required = true)),
    ) { context, args -> intentionSeed(context, args) },

    DebugCommandSpec(
        name = "intentions.setStatus",
        summary = "改画像状态",
        args = listOf(
            DebugArgSpec("id", "string", required = true),
            DebugArgSpec("status", "string", required = true),
        ),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val status = args.stringArg("status")?.uppercase()
            ?.let { runCatching { IntentionStatus.valueOf(it) }.getOrNull() }
            ?: throw DebugCommandException("BAD_REQUEST", "status 不合法", httpStatus = 400)
        context.koin.get<IntentionRepository>().updateStatus(id, status)
        buildJsonObject {
            put("id", id)
            put("status", status.name)
        }
    },

    DebugCommandSpec(
        name = "goals.seed",
        summary = "写入目标/承诺",
        args = listOf(DebugArgSpec("items", "array", required = true)),
    ) { context, args -> goalSeed(context, args) },

    DebugCommandSpec(
        name = "goals.complete",
        summary = "把目标标成完成",
        args = listOf(DebugArgSpec("id", "string", required = true)),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val now = context.koin.get<TimeProvider>().nowMillis()
        context.koin.get<GoalRepository>().setStatus(id, GoalStatus.DONE, now)
        buildJsonObject {
            put("id", id)
            put("status", GoalStatus.DONE.name)
        }
    },

    DebugCommandSpec(
        name = "proactive.scan",
        summary = "立即跑一次日程/目标主动扫描",
    ) { context, _ ->
        val engine = context.koin.get<ProactiveEngine>()
        val calendar = engine.scanCalendar()
        val goals = engine.scanGoals()
        buildJsonObject {
            putJsonObject("calendar") {
                put("created", calendar.created)
                put("skipped", calendar.skipped)
            }
            putJsonObject("goals") {
                put("created", goals.created)
                put("skipped", goals.skipped)
            }
        }
    },

    DebugCommandSpec(
        name = "proactive.list",
        summary = "列出主动建议",
        args = listOf(DebugArgSpec("status", "string", description = "PENDING/SHOWN/DISMISSED/ACTED")),
    ) { context, args ->
        val status = args.stringArg("status")?.uppercase()
            ?.let { runCatching { ProactiveStatus.valueOf(it) }.getOrNull() }
        val items = context.koin.get<ProactiveRepository>().all()
            .filter { status == null || it.status == status }
        buildJsonObject {
            putJsonArray("suggestions") {
                items.forEach { add(encode(ProactiveSuggestion.serializer(), it)) }
            }
        }
    },

    DebugCommandSpec(
        name = "proactive.setStatus",
        summary = "改主动建议状态",
        args = listOf(
            DebugArgSpec("id", "string", required = true),
            DebugArgSpec("status", "string", required = true),
        ),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val status = args.stringArg("status")?.uppercase()
            ?.let { runCatching { ProactiveStatus.valueOf(it) }.getOrNull() }
            ?: throw DebugCommandException("BAD_REQUEST", "status 不合法", httpStatus = 400)
        context.koin.get<ProactiveRepository>().setStatus(id, status)
        buildJsonObject {
            put("id", id)
            put("status", status.name)
        }
    },

    DebugCommandSpec(
        name = "recollections.list",
        summary = "列出回忆",
    ) { context, _ ->
        val items = context.koin.get<RecollectionRepository>().all()
        buildJsonObject {
            putJsonArray("recollections") {
                items.forEach { add(encode(Recollection.serializer(), it)) }
            }
        }
    },

    DebugCommandSpec(
        name = "recollections.generate",
        summary = "立即生成一段回忆",
    ) { context, _ -> generateRecollection(context) },

    DebugCommandSpec(
        name = "audits.list",
        summary = "最近审计",
        args = listOf(DebugArgSpec("limit", "int", description = "默认 100")),
    ) { context, args ->
        val limit = (args.intArg("limit") ?: 100).coerceIn(1, 500)
        val items = context.koin.get<AgentAuditRepository>().observeRecent(limit).first()
        buildJsonObject {
            putJsonArray("audits") {
                items.forEach { add(encode(AgentAuditEntry.serializer(), it)) }
            }
        }
    },

    DebugCommandSpec(
        name = "timers.list",
        summary = "列出已排的倒计时",
    ) { context, _ ->
        val items = context.koin.get<TimerRepository>().all()
        buildJsonObject {
            putJsonArray("timers") {
                items.forEach {
                    add(encode(com.memi.domain.repository.PendingTimer.serializer(), it))
                }
            }
        }
    },

    DebugCommandSpec(
        name = "timers.cancelAll",
        summary = "取消全部倒计时（含系统闹钟）",
    ) { context, _ ->
        val repository = context.koin.get<TimerRepository>()
        val facade = context.koin.get<AgentFacade>()
        var cancelled = 0
        repository.all().forEach { timer ->
            runCatching { facade.cancelTimer(timer.notificationId) }
            runCatching { repository.remove(timer.notificationId) }
            cancelled++
        }
        buildJsonObject { put("cancelled", cancelled) }
    },
)

private suspend fun intentionSeed(context: DebugContext, args: JsonObject): JsonObject {
    val array = args["items"] as? JsonArray
        ?: throw DebugCommandException("BAD_REQUEST", "items 必须是数组", httpStatus = 400)
    val repository = context.koin.get<IntentionRepository>()
    val now = context.koin.get<TimeProvider>().nowMillis()
    val ids = mutableListOf<String>()
    for (element in array) {
        val obj = element as? JsonObject ?: continue
        val subject = obj.stringArg("subject") ?: continue
        val statement = obj.stringArg("statement") ?: continue
        val profile = IntentionProfile(
            id = obj.stringArg("id") ?: Ids.newId("int"),
            kind = obj.stringArg("kind")?.uppercase()
                ?.let { runCatching { IntentionKind.valueOf(it) }.getOrNull() }
                ?: IntentionKind.PREFERENCE,
            subject = subject,
            statement = statement,
            contexts = obj.stringListArg("contexts").orEmpty(),
            confidence = (obj.floatArg("confidence") ?: 0.6f).coerceIn(0.1f, 0.8f),
            evidenceCount = obj.intArg("evidenceCount") ?: 1,
            firstSeenAt = obj.longArg("firstSeenAt") ?: now,
            lastSeenAt = obj.longArg("lastSeenAt") ?: now,
            lastVerifiedAt = obj.longArg("lastVerifiedAt") ?: now,
            status = obj.stringArg("status")?.uppercase()
                ?.let { runCatching { IntentionStatus.valueOf(it) }.getOrNull() }
                ?: IntentionStatus.ACTIVE,
            sourceSessionId = obj.stringArg("sessionId"),
        )
        repository.upsert(profile)
        ids += profile.id
    }
    return buildJsonObject {
        put("created", ids.size)
        putJsonArray("ids") { ids.forEach { add(it) } }
    }
}

private suspend fun goalSeed(context: DebugContext, args: JsonObject): JsonObject {
    val array = args["items"] as? JsonArray
        ?: throw DebugCommandException("BAD_REQUEST", "items 必须是数组", httpStatus = 400)
    val repository = context.koin.get<GoalRepository>()
    val dueParser = context.koin.get<GoalDueParser>()
    val now = context.koin.get<TimeProvider>().nowMillis()
    val ids = mutableListOf<String>()
    for (element in array) {
        val obj = element as? JsonObject ?: continue
        val title = obj.stringArg("title") ?: continue
        val dueAt = obj.longArg("dueAt") ?: dueParser.parse(obj.stringArg("dueHint"))
        val goal = Goal(
            id = obj.stringArg("id") ?: Ids.newId("goal"),
            title = title,
            source = obj.stringArg("source")?.uppercase()
                ?.let { runCatching { GoalSource.valueOf(it) }.getOrNull() }
                ?: GoalSource.SELF,
            status = obj.stringArg("status")?.uppercase()
                ?.let { runCatching { GoalStatus.valueOf(it) }.getOrNull() }
                ?: GoalStatus.OPEN,
            createdAt = obj.longArg("createdAt") ?: now,
            dueAt = dueAt,
            note = obj.stringArg("note"),
            sessionId = obj.stringArg("sessionId"),
        )
        repository.insert(goal)
        ids += goal.id
    }
    return buildJsonObject {
        put("created", ids.size)
        putJsonArray("ids") { ids.forEach { add(it) } }
    }
}

private fun generateRecollection(context: DebugContext): JsonObject {
    val job = context.jobs.create("recollections.generate")
    val coroutine = context.scope.launch {
        try {
            val recollection = context.koin.get<RecollectionWriter>().generate(force = true)
            job.complete(
                buildJsonObject {
                    if (recollection == null) {
                        put("created", false)
                    } else {
                        put("created", true)
                        put("recollection", encode(Recollection.serializer(), recollection))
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
    return buildJsonObject { put("jobId", job.id) }
}

private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement =
    debugJson.encodeToJsonElement(serializer, value)
