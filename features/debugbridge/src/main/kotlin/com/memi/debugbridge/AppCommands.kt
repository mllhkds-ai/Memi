package com.memi.debugbridge

import android.os.Process
import com.memi.domain.diagnostics.DebugEnvironment
import com.memi.domain.model.ModelCatalog
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.SettingsRepository
import com.memi.platform.MutableTimeProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal fun appCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "app.health",
        summary = "构建、进程、模型配置与调试桥状态",
    ) { context, _ -> health(context) },
)

private fun health(context: DebugContext): JsonElement {
    val environment = context.koin.get<DebugEnvironment>()
    val settings = context.koin.get<SettingsRepository>().settings.value
    val now = System.currentTimeMillis()
    return buildJsonObject {
        put("apiVersion", DEBUG_API_VERSION)
        put("pid", Process.myPid())
        put("uptimeMs", (now - context.startedAtWallMs).coerceAtLeast(0L))
        put("testMode", context.testMode)
        putJsonObject("app") {
            put("packageName", environment.packageName)
            put("versionName", environment.appVersion)
            put("versionCode", environment.versionCode)
            put("buildType", environment.buildType)
            put("sdkInt", environment.sdkInt)
            put("androidVersion", environment.androidVersion)
            put("device", "${environment.manufacturer} ${environment.model}".trim())
            put("abi", environment.abi)
            put("locale", environment.locale)
            put("timeZone", environment.timeZone)
        }
        putJsonObject("bridge") {
            put("port", context.port)
            put("startedAt", context.startedAtWallMs)
            put("uptimeMs", (now - context.startedAtWallMs).coerceAtLeast(0L))
        }
        putJsonObject("model") {
            put("configured", settings.hasApiKey || context.mock.enabled)
            put("hasKey", settings.hasApiKey)
            put("model", settings.model)
            put("baseUrlHost", ModelCatalog.hostOf(settings.baseUrl).orEmpty())
            put("temperature", settings.temperature)
            put("thinking", settings.enableThinking)
            put("mode", if (context.mock.enabled) "mock" else "real")
            put("mockEnabled", context.mock.enabled)
            put("mockInstalled", context.mock.installed)
        }
        putJsonObject("tools") {
            put("mode", context.tools.mode.label)
            put("installed", context.tools.installed)
        }
        putJsonObject("clock") {
            val provider = context.koin.get<TimeProvider>()
            val mutable = provider as? MutableTimeProvider
            if (mutable == null) {
                put("mode", "system")
            } else {
                put("mode", mutable.mode())
                mutable.fixedAtMillis()?.let { put("fixedAt", it) }
                put("offsetMs", mutable.offsetMillis())
                put("now", mutable.nowMillis())
            }
        }
    }
}
