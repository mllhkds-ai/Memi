package com.memi.debugbridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

internal fun JsonObject.stringArg(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.intArg(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.longArg(name: String): Long? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

internal fun JsonObject.floatArg(name: String): Float? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull()

internal fun JsonObject.boolArg(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.stringListArg(name: String): List<String>? {
    val element = this[name] ?: return null
    return runCatching {
        when (element) {
            is JsonArray -> element.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            is JsonPrimitive -> element.contentOrNull
                ?.split(',')
                ?.map { it.trim() }
                .orEmpty()
            else -> emptyList()
        }.filter { it.isNotEmpty() }
    }.getOrNull()
}
