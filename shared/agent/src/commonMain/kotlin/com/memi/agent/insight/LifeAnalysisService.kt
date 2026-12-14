package com.memi.agent.insight

import com.memi.domain.health.HealthSnapshot
import com.memi.domain.insight.LifeAnalysisSource
import com.memi.domain.insight.LifeObservation
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.PersonaDraft
import com.memi.domain.notification.NotificationDigest
import com.memi.domain.repository.PersonaRepository
import kotlin.math.roundToInt

/**
 * 生活页的「她怎么看」：只把聚合数字交给模型，不传通知正文。
 *
 * 不是自动生成，用户点一下才调用；模型没接或数据不足时返回 null，页面不会硬编一段。
 * 运动健康只以汇总数字参与，不包含原始记录。
 */
class LifeAnalysisService(
    private val languageModel: LanguageModel,
    private val personaRepository: PersonaRepository? = null,
) : LifeAnalysisSource {

    override val available: Boolean get() = languageModel.isConfigured

    override suspend fun analyze(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
        observations: List<LifeObservation>,
        health: HealthSnapshot?,
    ): String? {
        if (!available) return null
        val facts = buildFacts(usage, digest, observations, health)
        if (facts.isBlank()) return null
        val assistantName = assistantName()
        val prompt = LlmPrompt(
            system = "你是${assistantName}，一个陪伴型 AI。只根据给出的聚合数字写 2 到 3 句关心的话。" +
                "要把屏幕时间、通知和运动健康放在一起看，像聊天一样自然带出来：" +
                "对方最近有在动、睡得还行就轻轻肯定一句，没看到运动就别硬提，也不要逐项报数字。" +
                "不要编造数字，不要提‘数据/统计/模型/监测’，不要评判，不要列清单；" +
                "语气自然、口语化，像在跟熟悉的人说话。看不出什么就直说这几天挺平静的。",
            messages = listOf(
                LlmMessage(
                    role = "user",
                    content = "下面是最近的生活概况：\n$facts\n\n请写 2 到 3 句。",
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

    private suspend fun assistantName(): String =
        runCatching { personaRepository?.core()?.name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: PersonaDraft.DEFAULT_NAME

    private fun buildFacts(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
        observations: List<LifeObservation>,
        health: HealthSnapshot?,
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
            appendLine("今天收到 ${digest.total} 条消息通知，来自 ${digest.appCount} 个应用。")
            digest.topApps.take(2).forEach {
                appendLine("其中「${it.label}」发了 ${it.count} 条。")
            }
            if (digest.otpCount > 0) {
                appendLine("另有 ${digest.otpCount} 条验证码，只计数、没保存内容。")
            }
        }
        if (health?.available == true) {
            val healthFacts = buildList {
                if (health.stepsToday > 0 || health.stepsWeek > 0) {
                    add("今天走了 ${health.stepsToday} 步，本周累计 ${health.stepsWeek} 步。")
                }
                if (health.distanceTodayMeters > 0.0) {
                    add("今天距离约 ${formatDistance(health.distanceTodayMeters)}。")
                }
                if (health.activeCaloriesToday > 0.0) {
                    add("今天活动消耗约 ${health.activeCaloriesToday.roundToInt()} 千卡。")
                }
                health.averageHeartRateToday?.let { add("今天平均心率约 $it 次/分。") }
                health.restingHeartRate?.let { add("最近静息心率约 $it 次/分。") }
                health.sleepMinutesLastNight?.let { add("昨晚睡了 ${formatMinutes(it)}。") }
                if (health.workoutMinutesWeek > 0) {
                    add("本周运动 ${health.workoutMinutesWeek} 分钟。")
                }
                if (health.workouts.isNotEmpty()) {
                    add(
                        "最近的运动：" + health.workouts.take(2).joinToString("、") {
                            "${it.label} ${it.minutes} 分钟"
                        } + "。",
                    )
                }
                if (health.devices.isNotEmpty()) {
                    add("数据来自设备：${health.devices.joinToString("、")}。")
                } else if (health.sources.isNotEmpty()) {
                    add("数据来源：${health.sources.joinToString("、")}。")
                }
            }
            if (healthFacts.isNotEmpty()) {
                appendLine("运动与健康：")
                healthFacts.forEach { appendLine("- $it") }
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

private fun formatDistance(meters: Double): String {
    if (meters < 1000.0) return "${meters.roundToInt()} 米"
    val hundredths = (meters / 10.0).roundToInt()
    val whole = hundredths / 100
    val fraction = hundredths % 100
    return if (fraction == 0) {
        "$whole 公里"
    } else {
        "$whole.${fraction.toString().padStart(2, '0')} 公里"
    }
}
