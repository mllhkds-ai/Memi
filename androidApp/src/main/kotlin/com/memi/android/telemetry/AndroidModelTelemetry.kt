package com.memi.android.telemetry

import android.util.Log
import com.memi.agent.generation.PromptCacheReport
import com.memi.agent.routing.RouteDecision
import com.memi.domain.telemetry.LlmUsage
import com.memi.domain.telemetry.LlmUsageSink

/**
 * 模型调用的本地观测出口（先落 Logcat，后续设置页可以直接读这里的历史）。
 *
 * 两件事分开记：
 * - MemiUsage：真实 token 用量（只有非流式调用拿得到）；
 * - MemiCache：本地测算的上下文前缀复用率，衡量「稳定内容有没有放在前面」。
 */
class AndroidModelTelemetry : LlmUsageSink {

    override fun record(usage: LlmUsage) {
        Log.i(
            TAG_USAGE,
            "llm label=${usage.label} model=${usage.model} " +
                "prompt=${usage.promptTokens ?: "-"} " +
                "completion=${usage.completionTokens ?: "-"} " +
                "cached=${usage.cachedTokens ?: "-"}",
        )
    }

    fun onPromptCacheReport(report: PromptCacheReport) {
        val percent = (report.reuseRatio * 1000).toInt() / 10.0
        Log.i(
            TAG_CACHE,
            "prefix session=${report.sessionId} " +
                "reuse=$percent% " +
                "chars=${report.reusedChars}/${report.totalChars} " +
                "segments=${report.reusedMessages}/${report.totalMessages}",
        )
    }

    fun onRouteDecision(decision: RouteDecision) {
        Log.i(
            TAG_ROUTE,
            "route intent=${decision.intent} " +
                "tool=${decision.tool?.id ?: "-"} " +
                "skills=${if (decision.skillIds.isEmpty()) "-" else decision.skillIds.joinToString(",")} " +
                "confidence=${(decision.confidence * 100).toInt()}% " +
                "reason=${decision.reason}",
        )
    }

    private companion object {
        const val TAG_USAGE = "MemiUsage"
        const val TAG_CACHE = "MemiCache"
        const val TAG_ROUTE = "MemiRoute"
    }
}
