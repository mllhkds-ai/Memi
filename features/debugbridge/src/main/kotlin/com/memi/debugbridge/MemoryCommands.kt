package com.memi.debugbridge

import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryMaintenance
import com.memi.data.MemoryVectorInitializer
import com.memi.domain.model.EmbeddingModel
import com.memi.domain.model.Ids
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.TimeProvider
import com.memi.domain.text.TextSignals
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun memoryCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "memory.list",
        summary = "列出记忆",
        args = listOf(
            DebugArgSpec("status", "string", description = "ACTIVE/FADED/ARCHIVED"),
            DebugArgSpec("layer", "string"),
            DebugArgSpec("limit", "int", description = "默认 200"),
        ),
    ) { context, args -> memoryList(context, args) },

    DebugCommandSpec(
        name = "memory.seed",
        summary = "批量写入记忆（走仓库，自动建向量）",
        args = listOf(DebugArgSpec("items", "array", required = true)),
    ) { context, args -> memorySeed(context, args) },

    DebugCommandSpec(
        name = "memory.update",
        summary = "修改一条记忆的正文/重要度/状态",
        args = listOf(
            DebugArgSpec("id", "string", required = true),
            DebugArgSpec("content", "string"),
            DebugArgSpec("importance", "float"),
            DebugArgSpec("status", "string"),
        ),
    ) { context, args -> memoryUpdate(context, args) },

    DebugCommandSpec(
        name = "memory.delete",
        summary = "按 id 删除记忆",
        args = listOf(DebugArgSpec("ids", "string[]", required = true)),
    ) { context, args ->
        val ids = args.stringListArg("ids").orEmpty()
        context.koin.get<MemoryRepository>().deleteMany(ids)
        buildJsonObject { put("deleted", ids.size) }
    },

    DebugCommandSpec(
        name = "memory.recall",
        summary = "跑一次召回，返回卡片与向量命中",
        args = listOf(
            DebugArgSpec("text", "string", required = true),
            DebugArgSpec("limit", "int", description = "默认 10"),
        ),
    ) { context, args -> memoryRecall(context, args) },

    DebugCommandSpec(
        name = "memory.maintenance",
        summary = "跑一次后台整理（摘要/回忆/成长）",
        args = listOf(
            DebugArgSpec("sessionId", "string"),
            DebugArgSpec("force", "bool", description = "默认 true"),
        ),
    ) { context, args -> memoryMaintenance(context, args) },

    DebugCommandSpec(
        name = "vectors.status",
        summary = "向量索引状态",
    ) { context, _ ->
        val index = context.koin.get<MemoryVectorIndex>()
        buildJsonObject {
            put("state", index.status.value.state.name)
            put("backend", index.status.value.backend)
            put("dimension", index.status.value.dimension)
            put("count", runCatching { index.count() }.getOrDefault(0))
            index.status.value.detail?.let { put("detail", it) }
        }
    },

    DebugCommandSpec(
        name = "vectors.rebuild",
        summary = "补齐/重建向量索引",
    ) { context, _ ->
        val count = context.koin.get<MemoryVectorInitializer>().ensureIndexed()
        buildJsonObject { put("indexed", count) }
    },
)

private suspend fun memoryList(context: DebugContext, args: JsonObject): JsonObject {
    val status = args.stringArg("status")?.uppercase()
        ?.let { runCatching { MemoryStatus.valueOf(it) }.getOrNull() }
    val layer = args.stringArg("layer")?.uppercase()
        ?.let { runCatching { MemoryLayer.valueOf(it) }.getOrNull() }
    val limit = (args.intArg("limit") ?: 200).coerceIn(1, 2000)
    val items = context.koin.get<MemoryRepository>().all()
        .filter { status == null || it.status == status }
        .filter { layer == null || it.layer == layer }
        .take(limit)
    return buildJsonObject {
        put("count", items.size)
        putJsonArray("memories") {
            items.forEach { add(debugJson.encodeToJsonElement(MemoryItem.serializer(), it)) }
        }
    }
}

private suspend fun memorySeed(context: DebugContext, args: JsonObject): JsonObject {
    val array = args["items"] as? JsonArray
        ?: throw DebugCommandException("BAD_REQUEST", "items 必须是数组", httpStatus = 400)
    val repository = context.koin.get<MemoryRepository>()
    val now = context.koin.get<TimeProvider>().nowMillis()
    val ids = mutableListOf<String>()
    for (element in array) {
        val obj = element as? JsonObject ?: continue
        val content = obj.stringArg("content") ?: continue
        val createdAt = obj.longArg("createdAt") ?: now
        val item = MemoryItem(
            id = obj.stringArg("id") ?: Ids.newId("mem"),
            layer = obj.stringArg("layer")?.uppercase()
                ?.let { runCatching { MemoryLayer.valueOf(it) }.getOrNull() }
                ?: MemoryLayer.SEMANTIC,
            category = obj.stringArg("category")?.uppercase()
                ?.let { runCatching { MemoryCategory.valueOf(it) }.getOrNull() }
                ?: MemoryCategory.FACT,
            content = content,
            keywords = obj.stringListArg("keywords")
                ?: TextSignals.bigrams(content).take(16),
            importance = (obj.floatArg("importance") ?: 0.6f).coerceIn(0.05f, 0.98f),
            emotionalValence = (obj.floatArg("valence") ?: 0f).coerceIn(-1f, 1f),
            createdAt = createdAt,
            lastAccessedAt = obj.longArg("lastAccessedAt") ?: createdAt,
            accessCount = obj.intArg("accessCount") ?: 0,
            ttlAt = obj.longArg("ttlAt"),
            status = obj.stringArg("status")?.uppercase()
                ?.let { runCatching { MemoryStatus.valueOf(it) }.getOrNull() }
                ?: MemoryStatus.ACTIVE,
            sessionId = obj.stringArg("sessionId"),
            evidenceCount = obj.intArg("evidenceCount") ?: 1,
            lastSeenAt = obj.longArg("lastSeenAt") ?: createdAt,
        )
        repository.insert(item)
        ids += item.id
    }
    return buildJsonObject {
        put("created", ids.size)
        putJsonArray("ids") { ids.forEach { add(it) } }
    }
}

private suspend fun memoryUpdate(context: DebugContext, args: JsonObject): JsonObject {
    val id = args.stringArg("id")
        ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
    val repository = context.koin.get<MemoryRepository>()
    val current = repository.byIds(setOf(id)).firstOrNull()
        ?: throw DebugCommandException("NOT_FOUND", "记忆不存在：$id", httpStatus = 404)
    val updated = current.copy(
        content = args.stringArg("content") ?: current.content,
        importance = (args.floatArg("importance") ?: current.importance).coerceIn(0.05f, 0.98f),
        status = args.stringArg("status")?.uppercase()
            ?.let { runCatching { MemoryStatus.valueOf(it) }.getOrNull() }
            ?: current.status,
    )
    repository.update(updated)
    return buildJsonObject {
        put("memory", debugJson.encodeToJsonElement(MemoryItem.serializer(), updated))
    }
}

private suspend fun memoryRecall(context: DebugContext, args: JsonObject): JsonObject {
    val text = args.stringArg("text")
        ?: throw DebugCommandException("BAD_REQUEST", "text 不能为空", httpStatus = 400)
    val limit = (args.intArg("limit") ?: 10).coerceIn(1, 50)
    val perception = context.koin.get<com.memi.agent.perception.PerceptionEngine>()
        .analyze(text, emptyList())
    val digests = context.koin.get<MemoryGateway>().recall(text, perception)
    val embedding = context.koin.get<EmbeddingModel>()
    val index = context.koin.get<MemoryVectorIndex>()
    val vector = runCatching { embedding.embed(text) }.getOrNull()
    val hits = if (vector == null) emptyList() else runCatching { index.search(vector, limit) }
        .getOrDefault(emptyList())
    return buildJsonObject {
        put("query", text)
        putJsonObject("perception") {
            put("intent", perception.intent.name)
            put("emotion", perception.emotion.name)
        }
        putJsonArray("digests") {
            digests.forEach { digest ->
                add(
                    buildJsonObject {
                        put("id", digest.id)
                        put("layer", digest.layer.name)
                        put("content", digest.content)
                        put("importance", digest.importance)
                        put("score", digest.score)
                    },
                )
            }
        }
        putJsonArray("vectorHits") {
            hits.forEach { hit ->
                add(
                    buildJsonObject {
                        put("memoryId", hit.memoryId)
                        put("distance", hit.distance)
                    },
                )
            }
        }
    }
}

private fun memoryMaintenance(context: DebugContext, args: JsonObject): JsonObject {
    val job = context.jobs.create("memory.maintenance")
    val sessionId = args.stringArg("sessionId")
    val force = args.boolArg("force") ?: true
    val coroutine = context.scope.launch {
        try {
            val report = context.koin.get<MemoryMaintenance>().run(sessionId, force)
            job.complete(
                buildJsonObject {
                    if (report == null) {
                        put("ran", false)
                    } else {
                        put("ran", true)
                        put("sessionId", report.sessionId)
                        put("summarizedMessages", report.summarizedMessages)
                        put("newMemories", report.newMemories)
                        put("reinforcedMemories", report.reinforcedMemories)
                        put("digestUpdated", report.digestUpdated)
                        put("recollected", report.recollected)
                        report.growthReason?.let { put("growthReason", it) }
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
