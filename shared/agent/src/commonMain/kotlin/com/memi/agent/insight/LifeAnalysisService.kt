package com.memi.agent.insight

import com.memi.domain.insight.LifeAnalysisSource
import com.memi.domain.insight.LifeObservation
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.notification.NotificationDigest

/**
 * 生活页的「她怎么看」：只把聚合数字交给模型，不传通知正文。
 *
 * 不是自动生成，用户点一下才调用；模型没接或数据不足时返回 null，页面不会硬编一段。
 */
class LifeAnalysisService(
    private val languageModel: LanguageModel,
) : LifeAnalysisSource {

    override val available: Boolean get() = languageModel.isConfigured

    override suspend fun analyze(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
        observations: List<LifeObservation>,
    ): String? {
        if (!available) return null
        val facts = buildFacts(usage, digest, observations)
        if (facts.isBlank()) return null
        val prompt = LlmPrompt(
            system = "你是米米，一个陪伴型 AI。只根据给出的聚合数字写 2 到 3 句关心的话。" +
                "不要编造数字，不要提‘数据/统计/模型/监测’，不要评判，不要列清单；" +
                "语气自然、口语化，像在跟熟悉的人说话。看不出什么就直说这几天挺平静的。",
            messages = listOf(
                LlmMessage(
                    role = "user",
                    content = "下面是她最近的生活概况：\n$facts\n\n请写 2 到 3 句。",
                ),
            ),
            label = "life_analysis",
        )
        return runCatching { languageModel.complete(prompt, temperature = 0.7f) }
            .getOrNull()
            ?.trim()
            ?.take(MAX_REPLY_CHARS)
            ?.takeIf { it.isNotBlank() }
    }

    private fun buildFacts(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
        observations: List<LifeObservation>,
    ): String = buildString {
        if (usage?.available == true) {
            appendLine("今天屏幕时间约 ${formatMinutes(usage.todayMinutes)}。")
            if (usage.lateNightDays > 0) {
                appendLine("最近 ${usage.days} 天里有 ${usage.lateNightDays} 天过了 1 点还活跃。")
            }
            usage.topApps.take(3).forEach {
                appendLine("今天在「${it.appLabel}」上约 ${formatMinutes(it.minutes)}。")
            }
        }
        if (digest != null && !digest.isEmpty) {
            appendLine("今天收到 ${digest.total} 条通知，来自 ${digest.appCount} 个应用。")
            digest.topApps.take(2).forEach {
                appendLine("其中「${it.label}」发了 ${it.count} 条。")
            }
            if (digest.otpCount > 0) {
                appendLine("另有 ${digest.otpCount} 条验证码，只计数、没保存内容。")
            }
        }
        if (observations.isNotEmpty()) {
            appendLine("已经注意到的：")
            observations.forEach { appendLine("- ${it.text}") }
        }
    }

    private companion object {
        const val MAX_REPLY_CHARS = 320
    }
}

private fun formatMinutes(minutes: Int): String {
    if (minutes < 60) return "$minutes 分钟"
    val hours = minutes / 60
    val rest = minutes % 60
    return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
}
