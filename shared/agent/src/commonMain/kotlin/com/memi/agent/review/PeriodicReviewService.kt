package com.memi.agent.review

import com.memi.domain.health.HealthDataSource
import com.memi.domain.health.HealthPeriodSummary
import com.memi.domain.insight.PeriodicReviewSource
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.TimeProvider
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.review.ReviewGenerator
import com.memi.domain.review.ReviewMaterial
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewRepository
import com.memi.domain.review.StoredReview
import kotlinx.datetime.TimeZone
import kotlin.math.roundToInt

/**
 * 周/月回顾：固定时间生成一次，写进本地缓存；「生活」页只读结果。
 *
 * 接入模型后不再每次进页面调用，而是周日/月初晚上生成一次。
 * 模型没接或调用失败时用本地模板兜底，保证那一页始终有东西。
 */
class PeriodicReviewService(
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val languageModel: LanguageModel? = null,
    private val usageStatsSource: UsageStatsSource? = null,
    private val notificationDigestSource: NotificationDigestSource? = null,
    private val reviewRepository: ReviewRepository? = null,
    private val healthDataSource: HealthDataSource? = null,
    private val personaRepository: PersonaRepository? = null,
) : PeriodicReviewSource, ReviewGenerator {

    private val builder = ReviewMaterialBuilder(
        conversationRepository = conversationRepository,
        memoryRepository = memoryRepository,
        time = time,
        zone = zone,
        usageStatsSource = usageStatsSource,
        notificationDigestSource = notificationDigestSource,
        healthDataSource = healthDataSource,
    )

    override suspend fun weekly(): String = localLetter(builder.build(ReviewPeriod.WEEK))

    override suspend fun monthly(): String = localLetter(builder.build(ReviewPeriod.MONTH))

    override suspend fun generate(period: ReviewPeriod): StoredReview? {
        if (period == ReviewPeriod.DAY) return null
        val material = builder.build(period, includeLifeData = true)
        if (!hasAnything(material)) return null
        val generated = if (languageModel?.isConfigured == true) {
            runCatching { modelLetter(material) }.getOrNull()
        } else {
            null
        } ?: localLetter(material)
        val stored = StoredReview(
            period = period,
            text = generated,
            periodStart = material.startMillis,
            periodEnd = material.endMillis,
            generatedAt = time.nowMillis(),
        )
        runCatching { reviewRepository?.save(stored) }
        return stored
    }

    private fun hasAnything(material: ReviewMaterial): Boolean {
        val usage = material.usage
        val health = material.health
        return material.userTurns > 0 ||
            material.newMemories > 0 ||
            (usage?.available == true && usage.weekMinutes > 0) ||
            (material.notifications?.isEmpty == false) ||
            (health?.available == true && health.hasData)
    }

    private fun localLetter(material: ReviewMaterial): String {
        val label = if (material.period == ReviewPeriod.MONTH) "这个月" else "这周"
        if (material.userTurns == 0 && material.newMemories == 0) {
            val life = lifeLines(material).joinToString(" ")
            return if (life.isBlank()) {
                "${label}我们还没怎么聊。现在想从哪一件小事说起？"
            } else {
                "${label}我们还没怎么聊，但我留意到：$life 想从哪一件小事说起？"
            }
        }
        return buildString {
            append("${label}你和我聊了 ${material.userTurns} 轮，分布在 ${material.activeDays} 天。")
            if (material.newMemories == 0) {
                append("没有留下太多新记忆，但这段日子我都在。")
            } else {
                append("我记住了 ${material.newMemories} 件新小事")
                material.topMemory?.let { append("，比如「$it」") }
                append("。")
            }
            val life = lifeLines(material)
            if (life.isNotEmpty()) {
                append(" ")
                append(life.joinToString(" "))
            }
            append(" 不用急着给它下结论。挑一件最想留下的事，我们把它收好。")
        }
    }

    private fun lifeLines(material: ReviewMaterial): List<String> = buildList {
        material.usage?.takeIf { it.available }?.let { usage ->
            if (usage.weekMinutes > 0) {
                add("最近屏幕时间大约 ${formatMinutes(usage.weekMinutes)}。")
            }
            if (usage.lateNightDays > 0) {
                add("有 ${usage.lateNightDays} 天过了 1 点还醒着。")
            }
        }
        material.notifications?.takeIf { !it.isEmpty }?.let { digest ->
            add("这段时间收到 ${digest.total} 条消息通知，来自 ${digest.appCount} 个应用。")
        }
        material.health?.takeIf { it.available && it.hasData }?.let { health ->
            if (health.stepsTotal > 0) {
                add(
                    "你一共走了 ${formatStepCount(health.stepsTotal)}步" +
                        "，平均每天大约 ${health.stepsDailyAverage} 步。",
                )
            }
            if (health.workoutCount > 0) {
                val types = health.workoutTypes
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString("、")
                    ?.let { "，有$it" }
                    .orEmpty()
                add(
                    "动起来了 ${health.workoutCount} 次，加起来 ${formatMinutes(health.workoutMinutes)}" +
                        "$types。",
                )
            }
            health.sleepAverageMinutes?.let { average ->
                val nights = if (health.sleepNights > 0) "，有 ${health.sleepNights} 晚的记录" else ""
                add("晚上平均睡 ${formatMinutes(average)}$nights。")
            }
            health.restingHeartRate?.let { bpm ->
                add("静息心率大概 $bpm 次/分。")
            }
        }
    }

    private suspend fun modelLetter(material: ReviewMaterial): String {
        val label = if (material.period == ReviewPeriod.MONTH) "这个月" else "这周"
        val assistantName = assistantName()
        val facts = buildString {
            appendLine("周期：$label")
            appendLine("聊天：${material.userTurns} 轮，分布在 ${material.activeDays} 天，新记忆 ${material.newMemories} 件。")
            material.topMemory?.let { appendLine("印象最深的一件：$it") }
            material.usage?.takeIf { it.available }?.let { usage ->
                if (usage.weekMinutes > 0) appendLine("这段时间屏幕时间约 ${formatMinutes(usage.weekMinutes)}。")
                if (usage.lateNightDays > 0) appendLine("有 ${usage.lateNightDays} 天过了 1 点还醒着。")
                usage.topApps.take(3).forEach {
                    appendLine("常用：${it.appLabel} 约 ${formatMinutes(it.minutes)}。")
                }
            }
            material.notifications?.takeIf { !it.isEmpty }?.let { digest ->
                appendLine("这段时间收到 ${digest.total} 条消息通知，来自 ${digest.appCount} 个应用。")
                digest.topApps.take(2).forEach { appendLine("其中「${it.label}」发了 ${it.count} 条。") }
            }
            material.health?.takeIf { it.available && it.hasData }?.let { health ->
                appendHealthFacts(health)
            }
        }
        val prompt = LlmPrompt(
            system = "你是${assistantName}，一个陪伴型 AI。根据素材写一封 3 到 5 句的${label}回顾信。" +
                "把聊天、屏幕时间、通知和运动健康放在一起看，写成一段像写给熟悉的人的信，" +
                "不要把这些数字逐项罗列；运动健康只在素材里有的时候自然带一笔，" +
                "比如肯定对方有在动、睡得怎么样，没有就别提。" +
                "只写素材里出现的事，不要编造数字；不要提‘数据/统计/模型/监测’，不要列清单；" +
                "不要评判、不要说教；语气自然、温柔、像在跟熟悉的人说话。",
            messages = listOf(
                LlmMessage(role = "user", content = "素材：\n$facts\n请写这封回顾。"),
            ),
            label = "periodic_review",
        )
        return languageModel!!.complete(prompt, temperature = 0.7f)
            .trim()
            .take(MAX_LETTER_CHARS)
    }

    private fun StringBuilder.appendHealthFacts(health: HealthPeriodSummary) {
        appendLine("运动与健康：")
        if (health.stepsTotal > 0) {
            appendLine(
                "一共走了 ${formatStepCount(health.stepsTotal)}步，日均约 ${health.stepsDailyAverage} 步。",
            )
        }
        if (health.workoutCount > 0) {
            val types = health.workoutTypes
                .takeIf { it.isNotEmpty() }
                ?.let { "（${it.joinToString("、")}）" }
                .orEmpty()
            appendLine("运动 ${health.workoutCount} 次，共 ${formatMinutes(health.workoutMinutes)}$types。")
        }
        health.sleepAverageMinutes?.let { average ->
            val nights = if (health.sleepNights > 0) "，${health.sleepNights} 晚有记录" else ""
            appendLine("晚上平均睡 ${formatMinutes(average)}$nights。")
        }
        health.restingHeartRate?.let { appendLine("静息心率约 $it 次/分。") }
        health.averageHeartRate?.let { appendLine("这段时间平均心率约 $it 次/分。") }
        if (health.devices.isNotEmpty()) {
            appendLine("数据来自设备：${health.devices.joinToString("、")}。")
        } else if (health.sources.isNotEmpty()) {
            appendLine("数据来源：${health.sources.joinToString("、")}。")
        }
    }

    private suspend fun assistantName(): String =
        runCatching { personaRepository?.core()?.name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: PersonaDraft.DEFAULT_NAME

    private fun formatMinutes(minutes: Int): String {
        if (minutes < 60) return "$minutes 分钟"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
    }

    private fun formatStepCount(steps: Int): String {
        if (steps < 10_000) return steps.toString()
        val tenths = (steps / 1000.0).roundToInt()
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0) "${whole}万" else "${whole}.${fraction}万"
    }

    private companion object {
        const val MAX_LETTER_CHARS = 600
    }
}
