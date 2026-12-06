package com.memi.domain.model

import kotlinx.serialization.Serializable

/**
 * 人格的慢变量层：出厂人格（[PersonaCore]）不变，她用久了自己会挪一点点。
 *
 * 为什么单独一层而不是直接改 [PersonaCore]：
 * 1. 身份锚点、边界锚点必须永远不动，混在一起迟早被某个整理任务写坏；
 * 2. 出厂人格是用户亲手选的，直接改会让人觉得"她不是原来那个人了"；
 * 3. 只有把「她学到的部分」单独存，才能留档、能解释、能回退，也才能在页面上
 *    用一句人话说清"她这一个月哪里不一样了"。
 *
 * 四个刻度都是 0~1，0.5 表示出厂值。只允许极小的步进（见 [PROMOTION_STEP]），
 * 所以哪怕连着更新一个月，也只挪动几个百分点——这才叫"慢慢长"。
 */
@Serializable
data class PersonaGrowth(
    val version: Int = 1,
    /** 更会心疼人：先照顾情绪，句子更软。 */
    val warmth: Float = 0.5f,
    /** 更放松：敢开玩笑、敢用语气词、敢接梗。 */
    val playfulness: Float = 0.5f,
    /** 更愿意多说一点；低的时候她更爱听，更高时她会主动多讲两句。 */
    val talkativeness: Float = 0.5f,
    /** 更会注意到细节：记得住小变化、会追问一句。 */
    val attentiveness: Float = 0.5f,
    /** 她怎么称呼你。只有你明确让她这么叫（比如「叫我小林」）才会出现。 */
    val nickname: String? = null,
    /** 你们之间真实发生过的、值得留一笔的时刻。 */
    val moments: List<GrowthMoment> = emptyList(),
    val updatedAt: Long = 0L,
    /** 最近一次长大是什么时候；冷却期用。 */
    val lastPromotedAt: Long = 0L,
    /** 一共长大过几次。 */
    val promotions: Int = 0,
) {
    fun dial(kind: GrowthDial): Float = when (kind) {
        GrowthDial.WARMTH -> warmth
        GrowthDial.PLAYFULNESS -> playfulness
        GrowthDial.TALKATIVENESS -> talkativeness
        GrowthDial.ATTENTIVENESS -> attentiveness
    }

    fun withDial(kind: GrowthDial, value: Float): PersonaGrowth = when (kind) {
        GrowthDial.WARMTH -> copy(warmth = value)
        GrowthDial.PLAYFULNESS -> copy(playfulness = value)
        GrowthDial.TALKATIVENESS -> copy(talkativeness = value)
        GrowthDial.ATTENTIVENESS -> copy(attentiveness = value)
    }

    /**
     * 相比出厂设置，哪一个刻度挪得最多、往哪个方向。
     * 人格页用它挑一句人话来描述"她现在的样子"，而不是把四个数字摊给用户看。
     */
    fun dominantShift(): Pair<GrowthDial, Float>? {
        val shift = GrowthDial.entries
            .map { it to (dial(it) - NEUTRAL) }
            .filter { kotlin.math.abs(it.second) >= VISIBLE_SHIFT }
            .maxByOrNull { kotlin.math.abs(it.second) }
        return shift
    }

    companion object {
        /** 出厂值：四个刻度都停在中位。 */
        const val NEUTRAL = 0.5f

        /** 单次长大最多挪多少。0.03 ≈ 聊两个月才看得出语气变了。 */
        const val PROMOTION_STEP = 0.03f

        /** 刻度允许的区间：留出余量，避免长成另一个人。 */
        const val MIN_DIAL = 0.30f
        const val MAX_DIAL = 0.72f

        /** 小于这个幅度不值得一提，页面上不显示。 */
        const val VISIBLE_SHIFT = 0.04f

        /** 两次长大之间至少隔多久：五天。 */
        const val PROMOTION_COOLDOWN_MS = 5L * 24 * 60 * 60 * 1000

        fun default(): PersonaGrowth = PersonaGrowth()
    }
}

/** 可以慢变的四个刻度。 */
@Serializable
enum class GrowthDial {
    WARMTH,
    PLAYFULNESS,
    TALKATIVENESS,
    ATTENTIVENESS,
}

/** 一条「你们之间」的记号。 */
@Serializable
data class GrowthMoment(
    val id: String,
    val at: Long,
    val text: String,
)

/** 一次人格变化的历史留档，用于页面叙事与回退。 */
data class PersonaGrowthRecord(
    val version: Int,
    val reason: String,
    val growth: PersonaGrowth,
    val createdAt: Long,
)
