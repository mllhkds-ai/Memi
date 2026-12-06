package com.memi.debugbridge

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal class DebugApi(
    private val router: DebugCommandRouter,
    private val context: DebugContext,
) {

    fun handle(request: DebugHttpRequest): DebugHttpResponse {
        val started = System.nanoTime()
        var command = "http"
        return try {
            val data: JsonElement = when {
                request.method == "GET" && request.path == "/v1/health" -> {
                    command = "app.health"
                    execute(command, JsonObject(emptyMap()))
                }
                request.method == "GET" && request.path == "/v1/capabilities" -> {
                    command = "app.capabilities"
                    router.capabilities()
                }
                request.method == "POST" && request.path == "/v1/commands" -> {
                    val call = parseCall(request)
                    command = call.first
                    execute(call.first, call.second)
                }
                request.method == "GET" && request.path.startsWith("/v1/jobs/") -> {
                    command = "jobs.get"
                    val id = request.path.removePrefix("/v1/jobs/").trim('/')
                    val job = context.jobs.get(id)
                        ?: throw DebugCommandException(
                            code = "NOT_FOUND",
                            message = "job 不存在：$id",
                            httpStatus = 404,
                        )
                    val afterSeq = request.query["afterSeq"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val waitMs = request.query["waitMs"]?.toLongOrNull()?.coerceIn(0L, 25_000L) ?: 0L
                    job.snapshot(afterSeq, waitMs)
                }
                request.method == "POST" &&
                    request.path.startsWith("/v1/jobs/") &&
                    request.path.endsWith("/cancel") -> {
                    command = "jobs.cancel"
                    val id = request.path
                        .removePrefix("/v1/jobs/")
                        .removeSuffix("/cancel")
                        .trim('/')
                    val cancelled = context.jobs.cancel(id)
                    if (!cancelled) {
                        throw DebugCommandException(
                            code = "NOT_FOUND",
                            message = "job 不存在：$id",
                            httpStatus = 404,
                        )
                    }
                    buildJsonObject {
                        put("jobId", id)
                        put("cancelled", true)
                    }
                }
                else -> throw DebugCommandException(
                    code = "NOT_FOUND",
                    message = "未知端点：${request.method} ${request.path}",
                    httpStatus = 404,
                )
            }
            DebugHttpResponse.json(200, successEnvelope(data, meta(command, started)))
        } catch (error: DebugCommandException) {
            DebugHttpResponse.json(
                error.httpStatus,
                errorEnvelope(
                    code = error.code,
                    message = error.message ?: "命令失败",
                    hint = error.hint,
                    details = error.details,
                    meta = meta(command, started),
                ),
            )
        } catch (_: TimeoutCancellationException) {
            DebugHttpResponse.json(
                200,
                errorEnvelope(
                    code = "TIMEOUT",
                    message = "命令超时",
                    hint = "用 GET /v1/jobs/{id} 查看长任务，或调大 CLI --timeout",
                    meta = meta(command, started),
                ),
            )
        } catch (error: Exception) {
            DebugHttpResponse.json(
                500,
                errorEnvelope(
                    code = "INTERNAL",
                    message = error.message ?: error::class.simpleName.orEmpty(),
                    meta = meta(command, started),
                ),
            )
        }
    }

    private fun parseCall(request: DebugHttpRequest): Pair<String, JsonObject> {
        val root = runCatching {
            debugJson.parseToJsonElement(request.bodyText) as? JsonObject
        }.getOrNull() ?: throw DebugCommandException(
            code = "BAD_REQUEST",
            message = "请求体必须是 JSON 对象",
            httpStatus = 400,
        )
        val name = (root["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) {
            throw DebugCommandException(
                code = "BAD_REQUEST",
                message = "缺少 name",
                httpStatus = 400,
            )
        }
        val args = root["args"] as? JsonObject ?: JsonObject(emptyMap())
        return name to args
    }

    private fun execute(name: String, args: JsonObject): JsonElement = runBlocking {
        withTimeout(COMMAND_TIMEOUT_MS) {
            router.execute(name, args, context)
        }
    }

    private fun meta(command: String, started: Long): JsonObject = buildJsonObject {
        put("apiVersion", DEBUG_API_VERSION)
        put("command", command)
        put("elapsedMs", (System.nanoTime() - started) / 1_000_000)
        put("testMode", context.testMode)
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 30_000L
    }
}
