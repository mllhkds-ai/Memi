package com.memi.agent.planning

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.SafetyRisk
import kotlin.random.Random

/**
 * 一轮说几条，只看已有信号，不让模型自由发挥。
 * 高风险与工具回执必须锁 1 条：情绪要稳，结果交给卡片。
 */
data class RhythmSignals(
    val risk: SafetyRisk = SafetyRisk.NONE,
    val intent: Intent = Intent.SMALL_TALK,
    val emotion: Emotion = Emotion.NEUTRAL,
    val emotionIntensity: Float = 0.3f,
    val hasToolOutcome: Boolean = false,
    val hasImage: Boolean = false,
    /** 当前消息之前 10 秒内用户又发了几条（不含当前这条）。 */
    val previousUserMessagesWithin10s: Int = 0,
    val intimacy: Int = 0,
    val textLength: Int = 0,
)

object ReplyRhythmPlanner {

    const val MAX_BUBBLES = 3

    /**
     * 一轮说几条。
     *
     * 除了几条硬性锁 1 的情况，其余按"对方说了多少 + 关系多近 + 情绪多强"打分，
     * 最后再叠一层小概率抖动：人本来就不会每轮都一个节奏，同一句话有时一口气说完，
     * 有时想到什么再补一句。抖动放在最后，不会把锁 1 的情况抖成两条。
     */
    fun bubbles(
        signals: RhythmSignals,
        variance: () -> Float = { Random.nextFloat() },
    ): Int {
        if (signals.risk != SafetyRisk.NONE) return 1
        if (signals.hasToolOutcome) return 1
        // 用户连发短句时合并成一条，不做复读机。
        if (signals.previousUserMessagesWithin10s >= 1) return 1
        if (signals.intent == Intent.GREETING || signals.intent == Intent.FAREWELL) return 1

        val negative = signals.emotion in listOf(
            Emotion.SADNESS,
            Emotion.ANXIETY,
            Emotion.ANGER,
        )
        val shareish = signals.intent == Intent.SHARE_FEELING || signals.intent == Intent.SMALL_TALK
        val base = when {
            negative && signals.emotionIntensity >= 0.85f && signals.textLength > 60 -> 3
            negative && signals.emotionIntensity >= 0.6f -> 2
            signals.emotion == Emotion.JOY && signals.emotionIntensity >= 0.7f -> 2
            signals.hasImage -> 2
            signals.intimacy >= 50 && signals.textLength >= 40 -> 2
            // 对方写了一长段，回两条不算多；这是日常对话里最常见的一次连发。
            signals.textLength >= 60 -> 2
            shareish && signals.textLength >= 30 && signals.intimacy >= 25 -> 2
            else -> 1
        }.coerceIn(1, MAX_BUBBLES)
        if (base > 1) return base

        // 基线是一条时，偶尔补一句：条件压在"对方说了几句"上，
        // 免得把"嗯嗯""在吗"这种话抖成两条。
        val roll = variance().coerceIn(0f, 0.999f)
        return if (signals.textLength >= 20 && roll < SUPPLEMENT_CHANCE) 2 else 1
    }

    /** 大约每五轮里有一轮会"想起来再补一句"。 */
    private const val SUPPLEMENT_CHANCE = 0.2f
}
