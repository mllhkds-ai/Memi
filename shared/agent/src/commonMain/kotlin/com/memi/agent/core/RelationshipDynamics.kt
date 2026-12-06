package com.memi.agent.core

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Mood
import com.memi.domain.model.TimeProvider
import kotlin.math.min
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 关系不是计数器。
 *
 * 以前每聊一轮亲密度 +1 或 +2，五十轮就封顶，从不回落——那不叫亲近，那叫打卡。
 * 现在它更像真实的相处：
 * - 每天涨得有上限，聊一整天和聊十分钟不一样，但不会刷；
 * - 冷落几天会往下掉一点，回来时会觉得"生分了一点点"，而不是永远停在满值；
 * - 闹别扭当场扣分，但一天里最多扣一次，不会因为一句气话被打回原点；
 * - 心情是**基线**，不是这一句的情绪：单条消息可以让她这一轮更软，
 *   但不会让她整体从「温柔」变成「兴奋」再变回来。
 *
 * 阶段门槛同时看亲密度、聊过的轮数和相处天数，避免一晚上把关系刷到"灵魂搭子"。
 */
class RelationshipDynamics(
    private val time: TimeProvider = TimeProvider { 0L },
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) {

    fun next(
        previous: DynamicState,
        perception: PerceptionResult,
        userText: String,
        now: Long = time.nowMillis(),
    ): DynamicState {
        val today = epochDay(now)
        val sameDay = previous.dailyGainEpochDay == today
        var dailyGain = if (sameDay) previous.dailyGain else 0f
        var intimacy = previous.intimacy.toFloat()

        // 1. 缺席衰减：跨天后的第一轮结算一次，连着的几轮不会重复扣。
        if (!sameDay && previous.lastInteractionAt > 0L) {
            val missedDays = (today - epochDay(previous.lastInteractionAt)).toInt() - 1
            if (missedDays >= 1) {
                intimacy -= min(MAX_ABSENCE_PENALTY, ABSENCE_PENALTY_PER_DAY * missedDays)
            }
        }

        // 2. 这一刻的加减分。
        val conflict = perception.emotion == Emotion.ANGER
        if (conflict) {
            // 一天最多扣一次，避免一句话被反复惩罚。
            if (!sameDay || previous.conflicts == 0) intimacy -= CONFLICT_PENALTY
        } else {
            val budget = (DAILY_GAIN_CAP - dailyGain).coerceAtLeast(0f)
            val gain = min(budget, intimacyGain(previous, perception, userText))
            if (gain > 0f) {
                dailyGain += gain
                intimacy += gain
            }
        }

        val carried = intimacy + previous.intimacyCarry
        val nextIntimacy = carried.toInt().coerceIn(0, 100)
        val carry = (carried - nextIntimacy).coerceAtLeast(0f)

        // 3. 阶段：只升不降，但升得比亲密度慢。
        val firstAt = when {
            previous.firstInteractionAt > 0L -> previous.firstInteractionAt
            else -> now
        }
        val daysTogether = (today - epochDay(firstAt)).toInt().coerceAtLeast(0) + 1
        val reached = stageFor(nextIntimacy, previous.totalTurns + 1, daysTogether)
        val stage = if (reached.ordinal > previous.growthStage.ordinal) reached else previous.growthStage

        // 4. 心情：这一轮的情绪只推动基线一点点。
        val target = moodFor(perception)
        val targetIntensity = targetIntensityFor(perception, target)
        val mood = when {
            // 安全风险必须立刻反映出来，不能让基线把「担心」压回去。
            perception.risk == SafetyRisk.SELF_HARM -> Mood.CONCERNED
            target == previous.mood -> target
            targetIntensity >= previous.moodIntensity + MOOD_FLIP_THRESHOLD -> target
            else -> previous.mood
        }
        val moodIntensity = if (mood == previous.mood) {
            previous.moodIntensity * 0.65f + targetIntensity * 0.35f
        } else {
            targetIntensity
        }.coerceIn(0.15f, 1f)

        val hour = localHour(now)
        val lateNight = hour >= 22 || hour < 2
        val laughing = perception.emotion == Emotion.JOY || LAUGH_MARKERS.any { it in userText }
        // 感知层说是「在讲感受」，那就是走心；不再要求额外证据——
        // 再卡一道情绪词或字数，会导致很多真的心事被算成闲聊。
        val deepTalk = perception.intent == Intent.SHARE_FEELING

        return previous.copy(
            mood = mood,
            moodIntensity = moodIntensity,
            intimacy = nextIntimacy,
            growthStage = stage,
            updatedAt = now,
            totalTurns = previous.totalTurns + 1,
            deepTalks = previous.deepTalks + if (deepTalk) 1 else 0,
            laughTurns = previous.laughTurns + if (laughing) 1 else 0,
            conflicts = previous.conflicts + if (conflict) 1 else 0,
            lateNightTurns = previous.lateNightTurns + if (lateNight) 1 else 0,
            firstInteractionAt = firstAt,
            lastInteractionAt = now,
            dailyGain = dailyGain,
            dailyGainEpochDay = today,
            intimacyCarry = carry,
        )
    }

    /**
     * 一次互动值多少亲密度。
     *
     * 愿意讲自己的事、讲得长、情绪明显，才是真的走近；
     * 只回一个「嗯」不该和倾诉一件心事拿一样的分。
     */
    private fun intimacyGain(
        previous: DynamicState,
        perception: PerceptionResult,
        userText: String,
    ): Float {
        var gain = BASE_GAIN
        gain += when (perception.intent) {
            Intent.SHARE_FEELING -> 0.9f
            Intent.MEMORY_QUERY -> 0.4f
            Intent.GREETING, Intent.FAREWELL -> -0.2f
            else -> 0f
        }
        if (perception.emotion != Emotion.NEUTRAL) gain += 0.3f
        if (perception.emotionIntensity >= 0.7f) gain += 0.3f
        if (userText.length >= 40) gain += 0.3f
        if (userText.length >= 120) gain += 0.2f
        // 刚认识时涨得快一点，熟了以后一次聊天推动得更少——真实关系也是这样边际递减的。
        val dimming = 1f - (previous.intimacy / 100f) * 0.5f
        return (gain * dimming).coerceAtLeast(0f)
    }

    private fun moodFor(perception: PerceptionResult): Mood = when {
        perception.risk == SafetyRisk.SELF_HARM -> Mood.CONCERNED
        perception.emotion == Emotion.ANGER -> Mood.SULKY
        perception.emotion in listOf(Emotion.SADNESS, Emotion.ANXIETY) -> Mood.GENTLE
        perception.emotion == Emotion.JOY && perception.emotionIntensity >= 0.7f -> Mood.EXCITED
        perception.emotion == Emotion.JOY -> Mood.HAPPY
        perception.intent == Intent.FAREWELL -> Mood.SLEEPY
        else -> Mood.CALM
    }

    private fun targetIntensityFor(perception: PerceptionResult, mood: Mood): Float = when (mood) {
        Mood.CALM, Mood.SLEEPY -> 0.3f
        Mood.SULKY -> 0.6f
        else -> perception.emotionIntensity.coerceIn(0.4f, 1f)
    }

    private fun epochDay(millis: Long): Long =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date.toEpochDays()

    private fun localHour(millis: Long): Int =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).hour

    companion object {
        private const val BASE_GAIN = 0.5f
        /** 一天最多涨这么多：聊十轮和聊一轮不会差出一个阶段。 */
        private const val DAILY_GAIN_CAP = 3.0f
        /** 一天没说话不扣，连着两天开始觉得生分。 */
        private const val ABSENCE_PENALTY_PER_DAY = 0.7f
        private const val MAX_ABSENCE_PENALTY = 6f
        private const val CONFLICT_PENALTY = 1.5f
        private const val MOOD_FLIP_THRESHOLD = 0.18f
        private const val DEEP_TALK_MIN_CHARS = 24
        private val LAUGH_MARKERS = listOf("哈哈", "嘿嘿", "笑死", "笑死我", "233", "xs", "😂", "🤣")

        /**
         * 阶段门槛：亲密度只是下限，还得真的处够久。
         * 不这样的话，一晚上的热聊就能直接跳到「灵魂搭子」。
         */
        fun stageFor(intimacy: Int, totalTurns: Int, daysTogether: Int): GrowthStage = when {
            intimacy >= 80 && totalTurns >= 320 && daysTogether >= 21 -> GrowthStage.SOULMATE
            intimacy >= 45 && totalTurns >= 100 && daysTogether >= 7 -> GrowthStage.BONDED
            intimacy >= 18 && totalTurns >= 20 && daysTogether >= 2 -> GrowthStage.COMPANION
            else -> GrowthStage.SEEDLING
        }

        /** 亲密度回落时阶段不降：一起走到过哪一步，不该因为几天没说话就被抹掉。 */
        fun nextStage(previous: GrowthStage, intimacy: Int, totalTurns: Int, daysTogether: Int): GrowthStage {
            val reached = stageFor(intimacy, totalTurns, daysTogether)
            return if (reached.ordinal > previous.ordinal) reached else previous
        }
    }
}
