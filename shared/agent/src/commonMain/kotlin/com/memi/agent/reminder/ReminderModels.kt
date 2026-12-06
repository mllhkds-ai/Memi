package com.memi.agent.reminder

/**
 * 一句话里的日期线索。
 *
 * 没说就留空：裁决层会把它当成"下一次"，而不是自作主张补一个明天。
 */
enum class ReminderDate { TODAY, TOMORROW, DAY_AFTER }

/**
 * 12 小时制的时段线索。
 *
 * 空着不是"默认早上"——对「一点」「八点」这种写法，空着就是**不知道是上午还是下午**，
 * 裁决层必须问清楚才排。
 */
enum class ReminderPeriod { EARLY_MORNING, MORNING, NOON, AFTERNOON, EVENING, NIGHT }

enum class ReminderOrigin { RULE, LLM, MERGED }

/**
 * 解析结果只描述"用户说了什么"，不描述"闹钟排到哪一刻"。
 *
 * 这是这次修复的核心：识别/理解可以来自规则或模型，但绝对时刻只能由
 * [ReminderResolver] 在确定性的日期算术里算出来。
 */
data class ReminderDraft(
    val label: String? = null,
    /** 原文里表示时间的那一段，用来在问句里回指，不参与换算。 */
    val timeText: String? = null,
    val date: ReminderDate? = null,
    val period: ReminderPeriod? = null,
    val hour: Int? = null,
    val minute: Int = 0,
    val durationMinutes: Int? = null,
    /**
     * 原文里有「下周三」「月底」这类还没支持的日期说法。
     *
     * 不能把它当成"今天/明天"去排：宁可问一句，也不要排错一天。
     */
    val needsExplicitDate: Boolean = false,
    val origin: ReminderOrigin = ReminderOrigin.RULE,
) {
    val hasTime: Boolean get() = durationMinutes != null || hour != null
}

data class ReminderCandidate(val triggerAt: Long, val text: String)

sealed interface ReminderResolution {
    /** 时间唯一、在未来：可以落闹钟。 */
    data class Arm(val triggerAt: Long, val label: String?) : ReminderResolution

    /** 时间有歧义或已经过去：先问，不落闹钟。 [draft] 要留在会话里等回答。 */
    data class Ask(
        val draft: ReminderDraft,
        val candidates: List<ReminderCandidate>,
        val question: String,
    ) : ReminderResolution

    /** 明确排不了（例如超过三天）：直接说清楚，不落闹钟。 */
    data class Reject(val reason: String) : ReminderResolution
}
