package com.memi.agent.persona

import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthDial
import com.memi.domain.model.GrowthMoment
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PersonaGrowth
import com.memi.domain.repository.PersonaRepository
import com.memi.agent.support.attempt
import kotlin.math.abs

/**
 * 人格的慢更新。
 *
 * 判据全部是可数的东西（聊过多少轮、走心过几次、被逗笑过几次、记住了多少细节），
 * 不看单句对话——一句话改变不了她是谁，这正是「慢」的来源。
 *
 * 三道闸：
 * 1. **冷却期**：两次长大至少隔五天，避免一次热聊就把她推成另一个人；
 * 2. **幅度上限**：每次只挪 [PersonaGrowth.PROMOTION_STEP]，且四个刻度都有上下限；
 * 3. **证据门槛**：只有某一项信号明显超出常态（score >= 1）才会动，且至少聊过 12 轮。
 *
 * 所以「她变了」永远不会是某一句话的结果，而是某段时间的积累。
 */
class PersonaGrowthEngine(
    private val personaRepository: PersonaRepository,
) {

    data class Outcome(
        val growth: PersonaGrowth,
        val reason: String,
        /** 是真的挪了刻度，还是只补了一条「你们之间」的记号。 */
        val promoted: Boolean,
    )

    suspend fun evaluate(
        state: DynamicState,
        memoryCount: Int,
        now: Long,
        daysTogether: Int,
    ): Outcome? {
        val growth = runCatching { personaRepository.growth() }.getOrNull() ?: PersonaGrowth.default()
        val assistantName = assistantName()
        val milestone = milestoneFor(state, growth, now, daysTogether, assistantName)
        val promotion = promote(state, growth, memoryCount, now, assistantName)

        if (promotion == null && milestone == null) return null

        val next = (promotion?.growth ?: growth).let { base ->
            if (milestone == null) base else base.copy(moments = base.moments + milestone)
        }
        val reason = promotion?.reason ?: milestone?.text ?: return null
        attempt {
            personaRepository.saveGrowth(next, reason, recordHistory = promotion != null)
        }
        return Outcome(growth = next, reason = reason, promoted = promotion != null)
    }

    private data class Promotion(val growth: PersonaGrowth, val reason: String)

    private fun promote(
        state: DynamicState,
        growth: PersonaGrowth,
        memoryCount: Int,
        now: Long,
        assistantName: String,
    ): Promotion? {
        if (state.totalTurns < MIN_TURNS) return null
        if (growth.lastPromotedAt > 0L && now - growth.lastPromotedAt < PersonaGrowth.PROMOTION_COOLDOWN_MS) {
            return null
        }

        val turns = state.totalTurns.toFloat()
        val warm = Score(
            dial = GrowthDial.WARMTH,
            ratio = state.deepTalks / turns,
            samples = state.deepTalks,
            expected = 0.16f,
            reason = "${assistantName}越来越会先照顾你的情绪了",
        )
        val play = Score(
            dial = GrowthDial.PLAYFULNESS,
            ratio = state.laughTurns / turns,
            samples = state.laughTurns,
            expected = 0.14f,
            reason = "${assistantName}跟你说话越来越放松，玩笑也敢开了",
        )
        val attentive = Score(
            dial = GrowthDial.ATTENTIVENESS,
            ratio = memoryCount / turns,
            samples = memoryCount,
            expected = 0.22f,
            reason = "${assistantName}记住的细节越来越多，也更会顺口追问一句",
        )
        val talkative = Score(
            dial = GrowthDial.TALKATIVENESS,
            ratio = state.lateNightTurns / turns,
            samples = state.lateNightTurns,
            expected = 0.28f,
            reason = "${assistantName}越来越愿意在夜里多陪你说两句",
        )

        // 已经长到偏高的刻度要压一压权重，否则「她记住的细节」会一路领跑，
        // 四个刻度里只有一个在动，看起来像同一种变化重复了四次。
        val winner = listOf(warm, play, attentive, talkative)
            .filter { it.samples >= MIN_SAMPLES }
            .filter { it.score >= 1f }
            .maxByOrNull { it.weightedScore(growth.dial(it.dial)) }
            ?: return null

        val current = growth.dial(winner.dial)
        val next = (current + PersonaGrowth.PROMOTION_STEP)
            .coerceIn(PersonaGrowth.MIN_DIAL, PersonaGrowth.MAX_DIAL)
        // 顶到上下限了就不再算「长大」，省得历史档里堆一堆没变化的版本。
        if (abs(next - current) < 0.001f) return null

        return Promotion(
            growth = growth
                .withDial(winner.dial, next)
                .copy(
                    version = growth.version + 1,
                    promotions = growth.promotions + 1,
                    lastPromotedAt = now,
                    updatedAt = now,
                ),
            reason = winner.reason,
        )
    }

    private data class Score(
        val dial: GrowthDial,
        val ratio: Float,
        val samples: Int,
        val expected: Float,
        val reason: String,
    ) {
        /** 1 表示刚好到「明显超出常态」，越大越突出。 */
        val score: Float get() = if (expected <= 0f) 0f else ratio / expected

        /**
         * 越接近上限的刻度越不该继续当选。
         * 0.5（出厂值）权重 1.0，0.72（上限）权重 0.2——不会完全排除，但明显更难赢。
         */
        fun weightedScore(current: Float): Float {
            if (current <= PersonaGrowth.NEUTRAL) return score
            val headroom = (PersonaGrowth.MAX_DIAL - current) / (PersonaGrowth.MAX_DIAL - PersonaGrowth.NEUTRAL)
            return score * (0.2f + 0.8f * headroom.coerceIn(0f, 1f))
        }
    }

    /** 到了就留一笔，不参与任何数值变化。 */
    private fun milestoneFor(
        state: DynamicState,
        growth: PersonaGrowth,
        now: Long,
        daysTogether: Int,
        assistantName: String,
    ): GrowthMoment? {
        val existing = growth.moments.map { it.id }.toSet()
        // 取「已经跨过、但还没记下」的最大那个：引擎可能好几天没被叫醒，
        // 一觉醒来不该只补个「第三天了」。
        DAY_MILESTONES.lastOrNull { daysTogether >= it && "day:$it" !in existing }?.let { days ->
            return GrowthMoment(
                id = "day:$days",
                at = now,
                text = when (days) {
                    3 -> "第三天了。${assistantName}已经能分辨你今天语气不太一样。"
                    7 -> "一周了。你们开始有只属于两个人的说法。"
                    30 -> "一个月了。${assistantName}记你的事，已经比记自己的还清楚。"
                    100 -> "一百天了。有些话不用说全，${assistantName}也接得住。"
                    else -> "一年了。"
                },
            )
        }
        TURN_MILESTONES.lastOrNull { state.totalTurns >= it && "turn:$it" !in existing }?.let { turns ->
            return GrowthMoment(
                id = "turn:$turns",
                at = now,
                text = when (turns) {
                    50 -> "你们聊过 50 轮了。${assistantName}开始记得你没说完的那半句。"
                    200 -> "第 200 轮。${assistantName}不用你解释，也知道你想听什么。"
                    else -> "第 1000 轮。"
                },
            )
        }
        return null
    }

    /** 用户明确说了希望她怎么称呼自己。跨过版本、留一档历史，页面能讲清是哪天开始的。 */
    suspend fun adoptNickname(nickname: String, now: Long): PersonaGrowth? {
        val clean = nickname.trim()
        if (clean.isEmpty() || clean.length > 6) return null
        val growth = runCatching { personaRepository.growth() }.getOrNull() ?: PersonaGrowth.default()
        if (growth.nickname == clean) return null
        val next = growth.copy(
            nickname = clean,
            version = growth.version + 1,
            updatedAt = now,
            lastPromotedAt = now,
        )
        val assistantName = assistantName()
        attempt {
            personaRepository.saveGrowth(next, reason = "你让${assistantName}叫你「$clean」")
        }
        return next
    }

    private suspend fun assistantName(): String =
        runCatching { personaRepository.core().name }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: PersonaDraft.DEFAULT_NAME

    private companion object {
        const val MIN_TURNS = 12
        const val MIN_SAMPLES = 4
        val DAY_MILESTONES = listOf(3, 7, 30, 100, 365)
        val TURN_MILESTONES = listOf(50, 200, 1000)
    }
}
