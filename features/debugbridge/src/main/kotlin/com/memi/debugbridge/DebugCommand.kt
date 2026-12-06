package com.memi.debugbridge

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.koin.core.Koin

/** 命令失败时携带稳定错误码；HTTP 状态与业务错误分开。 */
internal class DebugCommandException(
    val code: String,
    message: String,
    val hint: String? = null,
    val details: JsonObject? = null,
    val httpStatus: Int = 200,
) : Exception(message)

internal data class DebugArgSpec(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String = "",
)

internal data class DebugCommandSpec(
    val name: String,
    val summary: String,
    val args: List<DebugArgSpec> = emptyList(),
    val handler: suspend (DebugContext, JsonObject) -> JsonElement,
)

internal class DebugContext(
    val app: Application,
    val koin: Koin,
    val scope: CoroutineScope,
    val startedAtElapsedMs: Long,
    val startedAtWallMs: Long,
    val testMode: Boolean,
    val port: Int,
    val jobs: DebugJobRegistry,
    val mock: MockModelController,
    val tools: ScriptedToolController,
)

internal class DebugCommandRouter(private val commands: List<DebugCommandSpec>) {

    private val byName = commands.associateBy { it.name }

    fun capabilities(): JsonObject = buildJsonObject {
        put("apiVersion", DEBUG_API_VERSION)
        putJsonArray("commands") {
            commands.forEach { command ->
                addJsonObject {
                    put("name", command.name)
                    put("summary", command.summary)
                    putJsonArray("args") {
                        command.args.forEach { arg ->
                            addJsonObject {
                                put("name", arg.name)
                                put("type", arg.type)
                                put("required", arg.required)
                                put("description", arg.description)
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun execute(name: String, args: JsonObject, context: DebugContext): JsonElement {
        val command = byName[name]
            ?: throw DebugCommandException(
                code = "NOT_FOUND",
                message = "未知命令：$name",
                hint = "用 GET /v1/capabilities 查看当前版本支持的命令",
                httpStatus = 404,
            )
        return command.handler(context, args)
    }
}
