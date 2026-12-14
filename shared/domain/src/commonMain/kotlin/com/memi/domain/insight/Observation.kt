package com.memi.domain.insight

import com.memi.domain.notification.NotificationDigest

data class AppUsage(
    val packageName: String,
    val appLabel: String,
    val minutes: Int,
)

/**
 * 一次「生活观察」所需的系统用量快照。
 *
 * 只包含聚合值，不包含原始事件流；[available] 为 false 时调用方应把它当成
 * 「读不到」而不是「今天没用手机」。
 */
data class UsageSnapshot(
    val available: Boolean,
    val days: Int = 7,
    val todayMinutes: Int = 0,
    val weekMinutes: Int = 0,
    val topApps: List<AppUsage> = emptyList(),
    val lateNightDays: Int = 0,
    val lastLateNightAt: Long? = null,
    val longestTodayMinutes: Int = 0,
    val longestTodayApp: String? = null,
)

enum class ObservationKind {
    LATE_NIGHT,
    SCREEN_TIME,
    APP_BINGE,
    NOTIFICATION_OVERLOAD,
}

data class LifeObservation(
    val kind: ObservationKind,
    val text: String,
    val evidence: String,
    val confidence: Float = 0.7f,
)

/**
 * 端侧规则引擎：只把已经聚合好的数字翻成「一句人话」。
 *
 * 刻意不在这里做 LLM 判断：
 * - 阈值可解释、可测试；
 * - 没有模型时也能工作；
 * - 不会把「今天用了 4 小时手机」误说成「你抑郁了」。
 */
object ObservationEngine {

    private const val LATE_NIGHT_THRESHOLD_DAYS = 2
    private const val HEAVY_SCREEN_MINUTES = 240
    private const val APP_BINGE_MINUTES = 120
    private const val NOTIFICATION_TOTAL_THRESHOLD = 60
    private const val NOTIFICATION_APP_THRESHOLD = 30

    fun observe(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
    ): List<LifeObservation> {
        val observations = mutableListOf<LifeObservation>()

        if (usage?.available == true) {
            if (usage.lateNightDays >= LATE_NIGHT_THRESHOLD_DAYS) {
                observations += LifeObservation(
                    kind = ObservationKind.LATE_NIGHT,
                    text = "这周有 ${usage.lateNightDays} 天过了 1 点还没睡，今晚要不要早点放下手机？",
                    evidence = "最近 ${usage.days} 天里有 ${usage.lateNightDays} 天最后活跃在 1 点后",
                    confidence = 0.8f,
                )
            }
            val top = usage.topApps.firstOrNull()
            if (top != null && top.minutes >= APP_BINGE_MINUTES) {
                observations += LifeObservation(
                    kind = ObservationKind.APP_BINGE,
                    text = "今天在${top.appLabel}上花了 ${formatMinutes(top.minutes)}，眼睛该歇会儿了。",
                    evidence = "今日使用时长最高：${top.appLabel} ${formatMinutes(top.minutes)}",
                    confidence = 0.75f,
                )
            } else if (usage.todayMinutes >= HEAVY_SCREEN_MINUTES) {
                observations += LifeObservation(
                    kind = ObservationKind.SCREEN_TIME,
                    text = "今天屏幕时间 ${formatMinutes(usage.todayMinutes)}，比平时多一点，记得起来走走。",
                    evidence = "今日所有应用前台合计 ${formatMinutes(usage.todayMinutes)}",
                    confidence = 0.7f,
                )
            }
        }

        if (digest != null && !digest.isEmpty) {
            val topAppCount = digest.topApps.firstOrNull()?.count ?: 0
            if (digest.total >= NOTIFICATION_TOTAL_THRESHOLD ||
                topAppCount >= NOTIFICATION_APP_THRESHOLD
            ) {
                observations += LifeObservation(
                    kind = ObservationKind.NOTIFICATION_OVERLOAD,
                    text = "今天有 ${digest.total} 条消息通知，来自 ${digest.appCount} 个应用，难怪会觉得吵。",
                    evidence = digest.topApps.firstOrNull()?.let {
                        "最多的是${it.label}（${it.count} 条）"
                    } ?: "通知总数 ${digest.total}",
                    confidence = 0.8f,
                )
            }
        }

        return observations
            .sortedByDescending { it.confidence }
            .take(MAX_OBSERVATIONS)
    }

    fun render(observations: List<LifeObservation>): String {
        if (observations.isEmpty()) {
            return "今天看起来挺平静的，没有需要特别说的事。"
        }
        return observations.joinToString("\n\n") { observation ->
            "${observation.text}\n（${observation.evidence}）"
        }
    }

    private fun formatMinutes(minutes: Int): String {
        if (minutes < 60) return "$minutes 分钟"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
    }

    private const val MAX_OBSERVATIONS = 3
}

interface UsageStatsSource {
    suspend fun snapshot(days: Int = 7): UsageSnapshot
}
