package com.memi.debugbridge

import com.memi.agent.card.ActionCardService
import com.memi.agent.skill.BuiltInSkills
import com.memi.agent.skill.SkillRouter
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.MessageProjection
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.SkillSettingsRepository
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun cardSkillCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "cards.list",
        summary = "列出动作卡（默认只列待处理）",
        args = listOf(
            DebugArgSpec("state", "string", description = "PENDING/RUNNING/SUCCESS..."),
            DebugArgSpec("limit", "int", description = "默认 100"),
        ),
    ) { context, args -> cardsList(context, args) },

    DebugCommandSpec(
        name = "cards.confirm",
        summary = "确认一张日历写入卡",
        args = listOf(DebugArgSpec("messageId", "string", required = true)),
    ) { context, args ->
        val id = args.stringArg("messageId")
            ?: throw DebugCommandException("BAD_REQUEST", "messageId 不能为空", httpStatus = 400)
        val result = context.koin.get<ActionCardService>().confirmCalendar(id)
        buildJsonObject {
            put("success", result.success)
            result.message?.let { put("message", it) }
        }
    },

    DebugCommandSpec(
        name = "cards.cancel",
        summary = "取消一张日历写入卡或倒计时卡",
        args = listOf(DebugArgSpec("messageId", "string", required = true)),
    ) { context, args -> cardsCancel(context, args) },

    DebugCommandSpec(
        name = "skills.list",
        summary = "技能目录与开关",
    ) { context, _ ->
        val settings = context.koin.get<SkillSettingsRepository>()
        val enabled = settings.enabledSkillIds.value
        buildJsonObject {
            putJsonArray("skills") {
                BuiltInSkills.all.forEach { skill ->
                    add(
                        buildJsonObject {
                            put("id", skill.id)
                            put("name", skill.name)
                            put("enabled", skill.id in enabled)
                            put("risk", skill.risk.name)
                            put("category", skill.category.name)
                            putJsonArray("triggers") { skill.triggers.forEach { add(it) } }
                        },
                    )
                }
            }
        }
    },

    DebugCommandSpec(
        name = "skills.set",
        summary = "开关技能",
        args = listOf(
            DebugArgSpec("id", "string", required = true),
            DebugArgSpec("enabled", "bool", required = true),
        ),
    ) { context, args ->
        val id = args.stringArg("id")
            ?: throw DebugCommandException("BAD_REQUEST", "id 不能为空", httpStatus = 400)
        val enabled = args.boolArg("enabled")
            ?: throw DebugCommandException("BAD_REQUEST", "enabled 不能为空", httpStatus = 400)
        context.koin.get<SkillSettingsRepository>().setSkillEnabled(id, enabled)
        buildJsonObject {
            put("id", id)
            put("enabled", enabled)
        }
    },

    DebugCommandSpec(
        name = "skills.route",
        summary = "跑一次技能路由",
        args = listOf(DebugArgSpec("text", "string", required = true)),
    ) { context, args ->
        val text = args.stringArg("text")
            ?: throw DebugCommandException("BAD_REQUEST", "text 不能为空", httpStatus = 400)
        val enabled = context.koin.get<SkillSettingsRepository>().enabledSkillIds.value
        val selections = context.koin.get<SkillRouter>().route(text, enabled)
        buildJsonObject {
            putJsonArray("selections") {
                selections.forEach { selection ->
                    add(
                        buildJsonObject {
                            put("id", selection.manifest.id)
                            put("name", selection.manifest.name)
                            put("score", selection.score)
                            put("reason", selection.reason)
                        },
                    )
                }
            }
        }
    },
)

private suspend fun cardsList(context: DebugContext, args: JsonObject): JsonObject {
    val state = args.stringArg("state")?.uppercase()
        ?.let { runCatching { ActionCardState.valueOf(it) }.getOrNull() }
    val limit = (args.intArg("limit") ?: 100).coerceIn(1, 500)
    val messages = context.koin.get<ConversationRepository>()
        .messagesSince(0L)
        .asReversed()
        .mapNotNull { message ->
            val payload = MessageProjection.actionCard(message) ?: return@mapNotNull null
            if (state != null && payload.state != state) return@mapNotNull null
            message to payload
        }
        .take(limit)
    return buildJsonObject {
        putJsonArray("cards") {
            messages.forEach { (message, payload) ->
                add(
                    buildJsonObject {
                        put("messageId", message.id)
                        put("sessionId", message.sessionId)
                        put("createdAt", message.createdAt)
                        put("payload", encode(ActionCardPayload.serializer(), payload))
                    },
                )
            }
        }
    }
}

private suspend fun cardsCancel(context: DebugContext, args: JsonObject): JsonObject {
    val id = args.stringArg("messageId")
        ?: throw DebugCommandException("BAD_REQUEST", "messageId 不能为空", httpStatus = 400)
    val message = context.koin.get<ConversationRepository>().messageById(id)
        ?: throw DebugCommandException("NOT_FOUND", "卡片消息不存在：$id", httpStatus = 404)
    val payload = MessageProjection.actionCard(message)
        ?: throw DebugCommandException("NOT_FOUND", "这条不是动作卡：$id", httpStatus = 404)
    val service = context.koin.get<ActionCardService>()
    val cancelled = if (payload.kind == ActionCardKind.TIMER) {
        service.cancelTimer(id)
    } else {
        service.cancelCalendar(id)
    }
    return buildJsonObject {
        put("messageId", id)
        put("cancelled", cancelled)
    }
}

private fun <T> encode(
    serializer: kotlinx.serialization.KSerializer<T>,
    value: T,
): JsonElement = debugJson.encodeToJsonElement(serializer, value)
