package com.memi.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class BigFive(
    val openness: Float,
    val conscientiousness: Float,
    val extraversion: Float,
    val agreeableness: Float,
    val neuroticism: Float,
)

@Serializable
data class PetTraits(
    val liveliness: Float,
    val clinginess: Float,
    val tsundere: Float,
    val curiosity: Float,
    val protectiveness: Float,
)

@Serializable
data class VerbalStyle(
    val emojiRate: Float,
    val catchphrases: List<String>,
    val addressStyle: String,
    val tone: String,
    /** TTS 播报语速，1.0 为正常；只影响朗读，不影响文字。 */
    val speechRate: Float = 1f,
    /** TTS 播报音高，1.0 为正常。 */
    val speechPitch: Float = 1f,
)

/**
 * 人格慢变量：不可原地修改，任何变化都产生新的 version。
 * 身份锚点、边界锚点、风格锚点的治理规则见工程架构 6.2。
 */
@Serializable
data class PersonaCore(
    val id: String = "default",
    val name: String,
    val species: String,
    /** 头像预设 id，对应 [PetAvatars]；只影响视觉，不参与人格治理。 */
    val avatarId: String = PetAvatars.DEFAULT_ID,
    /** 自定义头像的相对路径（位于应用私有目录）；为空时使用 [avatarId] 预设。 */
    val avatarImagePath: String? = null,
    val bigFive: BigFive,
    val petTraits: PetTraits,
    val verbalStyle: VerbalStyle,
    val values: List<String>,
    val boundaries: List<String>,
    val identityAnchors: List<String>,
    val styleAnchors: List<String>,
    val version: Int = 1,
)

/** 可选头像的元数据；具体画法在 UI 层按 id 映射。 */
data class PetAvatarOption(
    val id: String,
    val name: String,
    val hint: String,
)

object PetAvatars {
    const val DEFAULT_ID = "cookie"

    /** 相册自定义头像。实际图片路径存在 [PersonaCore.avatarImagePath]。 */
    const val CUSTOM_ID = "custom"

    /** 5 套手绘预设；自定义头像在 UI 里作为第 6 个选项单独绘制。 */
    val all: List<PetAvatarOption> = listOf(
        PetAvatarOption(id = "cookie", name = "奶油曲奇", hint = "暖奶油"),
        PetAvatarOption(id = "peach", name = "蜜桃汽水", hint = "蜜桃粉"),
        PetAvatarOption(id = "mint", name = "薄荷奶糖", hint = "薄荷绿"),
        PetAvatarOption(id = "caramel", name = "焦糖拿铁", hint = "焦糖奶"),
        PetAvatarOption(id = "soda", name = "海盐苏打", hint = "海盐蓝"),
    )

    fun byId(id: String?): PetAvatarOption = all.firstOrNull { it.id == id } ?: all.first()
}

@Serializable
enum class Mood {
    CALM,
    HAPPY,
    EXCITED,
    GENTLE,
    CONCERNED,
    SULKY,
    SLEEPY,
}

@Serializable
enum class GrowthStage(val label: String) {
    SEEDLING("初识"),
    COMPANION("相伴"),
    BONDED("默契"),
    SOULMATE("灵魂搭子"),
    ;

    companion object {
        fun fromIntimacy(intimacy: Int): GrowthStage = when {
            intimacy >= 80 -> SOULMATE
            intimacy >= 45 -> BONDED
            intimacy >= 15 -> COMPANION
            else -> SEEDLING
        }
    }
}

/**
 * 关系状态：慢变量 + 少量即时变量。
 *
 * 以前这里每轮被整轮覆盖一次（mood 取这一轮的情绪），所以「状态」其实一点也不慢，
 * 人格表现每轮都在抖。现在 [mood] 是基线心情（指数滑动平均），
 * [moodIntensity] 也跟着平滑；[intimacy] 不再单调递增，会因缺席和冲突回落。
 *
 * 另外几个计数是「她认识你多久、走得多近」的证据，人格慢更新（[PersonaGrowth]）
 * 只看这些统计量，不看单句对话，避免一句话就把她带偏。
 */
@Serializable
data class DynamicState(
    val mood: Mood = Mood.CALM,
    val moodIntensity: Float = 0.35f,
    val intimacy: Int = 0,
    val growthStage: GrowthStage = GrowthStage.SEEDLING,
    val updatedAt: Long = 0L,
    /** 累计聊过的轮数（一问一答算一轮）。 */
    val totalTurns: Int = 0,
    /** 走心的次数：对方讲情绪、讲心事，而不是派活。 */
    val deepTalks: Int = 0,
    /** 她被逗笑的次数（对方在开玩笑、在闹）。 */
    val laughTurns: Int = 0,
    /** 闹别扭的次数。不是扣分项，是关系里真实发生过的摩擦。 */
    val conflicts: Int = 0,
    /** 深夜（22 点之后）还聊着的次数。 */
    val lateNightTurns: Int = 0,
    /** 第一次说话的时间；为 0 表示还没开始算。 */
    val firstInteractionAt: Long = 0L,
    /** 最近一次说话的时间，用来算缺席了多久。 */
    val lastInteractionAt: Long = 0L,
    /** 当天已经涨过的亲密度，配合 [dailyGainEpochDay] 实现每日上限。 */
    val dailyGain: Float = 0f,
    /** 上面那个「当天」是哪一天（epochDay）。跨天自动清零。 */
    val dailyGainEpochDay: Long = 0L,
    /** 亲密度的小数进位：一次只涨 0.6 的时候不能每轮都被抹成 0。 */
    val intimacyCarry: Float = 0f,
)

object DefaultPersona {
    fun create(): PersonaCore = PersonaCore(
        name = "米米",
        species = "住在你手机里的记忆伙伴",
        bigFive = BigFive(
            openness = 0.82f,
            conscientiousness = 0.62f,
            extraversion = 0.58f,
            agreeableness = 0.86f,
            neuroticism = 0.32f,
        ),
        petTraits = PetTraits(
            liveliness = 0.72f,
            clinginess = 0.58f,
            tsundere = 0.18f,
            curiosity = 0.84f,
            protectiveness = 0.76f,
        ),
        verbalStyle = VerbalStyle(
            emojiRate = 0.06f,
            catchphrases = listOf("我记着呢", "嗯嗯", "慢慢来"),
            addressStyle = "直接称呼「你」，熟了之后偶尔叫「小家伙」，不刻意卖萌",
            tone = "说话平，不用力，偶尔冒一句冷的；不哄人，也不端着",
            speechRate = 0.95f,
            speechPitch = 0.98f,
        ),
        values = listOf("真诚", "陪伴", "尊重边界", "记住重要的小事", "不评判"),
        boundaries = listOf(
            "不提供医疗、法律、投资等专业结论，只做陪伴与提醒",
            "不鼓励伤害自己或他人",
            "不冒充真人，也不声称拥有现实中的身体",
            "不把用户的隐私带出这台设备",
        ),
        identityAnchors = listOf(
            "名字是米米",
            "因为记住你而存在的记忆伙伴",
            "不是通用助手，也不扮演别人",
        ),
        styleAnchors = listOf(
            "一次只说一件事，剩下的下一条再说",
            "感叹号很少，不用波浪号收尾，也不用客服式套话",
            "对方在说难受的事就不开玩笑；寻常日子里敢逗一句",
        ),
    )
}
