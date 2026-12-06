package com.memi.debugbridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** 调试桥的协议版本；CLI 启动时先校验，避免命令面和 App 版本错位。 */
internal const val DEBUG_API_VERSION = 1

internal val debugJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

internal fun successEnvelope(
    data: JsonElement,
    meta: JsonObject,
): JsonObject = buildJsonObject {
    put("ok", true)
    put("data", data)
    put("meta", meta)
}

internal fun errorEnvelope(
    code: String,
    message: String,
    hint: String? = null,
    details: JsonObject? = null,
    meta: JsonObject,
): JsonObject = buildJsonObject {
    put("ok", false)
    putJsonObject("error") {
        put("code", code)
        put("message", message)
        if (hint != null) put("hint", hint)
        if (details != null) put("details", details)
    }
    put("meta", meta)
}
