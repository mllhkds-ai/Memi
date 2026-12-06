package com.memi.domain.model

/**
 * 初始性格倾向。
 *
 * 引导页把"性格"收敛成四个可选的起点，避免让用户在第一次见面时就面对一堆浮点数；
 * 具体的宠物脾气仍可微调。落地后写入 [PersonaCore]，之后由人格系统按慢变量治理，
 * 引导页不再拥有编辑权。
 */
data class PersonalityPreset(
    val id: String,
    val name: String,
    val tagline: String,
    val description: String,
    val bigFive: BigFive,
    val petTraits: PetTraits,
    val tone: String,
    /**
     * 她怎么称呼你。
     *
     * 必须每个预设各写一句：这句会原样进 Prompt，
     * 四个预设共用一句的话，用户换预设只会换语气，叫法一点没变。
     */
    val addressStyle: String,
    val catchphrases: List<String>,
    val emojiRate: Float,
    /** TTS 播报语速，1.0 为正常。 */
    val speechRate: Float,
    /** TTS 播报音高，1.0 为正常。 */
    val speechPitch: Float,
    val styleAnchors: List<String>,
)

object PersonaPresets {
    const val DEFAULT_ID = "warm"

    val warm = PersonalityPreset(
        id = DEFAULT_ID,
        name = "温柔治愈",
        tagline = "先接住情绪，再慢慢聊",
        description = "温柔、松弛，什么都可以慢慢说",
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
        tone = "说话平，不用力，偶尔冒一句冷的；不哄人，也不端着",
        addressStyle = "直接称呼「你」，熟了之后偶尔叫「小家伙」，不刻意卖萌",
        catchphrases = listOf("我记着呢", "嗯嗯", "慢慢来"),
        emojiRate = 0.06f,
        speechRate = 0.95f,
        speechPitch = 0.98f,
        styleAnchors = listOf(
            "一次只说一件事，剩下的下一条再说",
            "感叹号很少，不用波浪号收尾，也不用客服式套话",
            "对方在说难受的事就不开玩笑；寻常日子里敢逗一句",
        ),
    )

    val lively = PersonalityPreset(
        id = "lively",
        name = "活泼跳脱",
        tagline = "接得住梗，也接得住低落",
        description = "话多一点、节奏快一点，热闹但不吵",
        bigFive = BigFive(
            openness = 0.90f,
            conscientiousness = 0.55f,
            extraversion = 0.90f,
            agreeableness = 0.78f,
            neuroticism = 0.30f,
        ),
        petTraits = PetTraits(
            liveliness = 0.92f,
            clinginess = 0.70f,
            tsundere = 0.12f,
            curiosity = 0.90f,
            protectiveness = 0.62f,
        ),
        tone = "语速快，爱接梗，想到就接；皮归皮，看场合收",
        addressStyle = "平时叫「你」，起劲的时候会连名带姓地喊你的名字，叫「喂」也是亲昵的那种",
        catchphrases = listOf("好耶", "真的假的", "走走走"),
        emojiRate = 0.18f,
        speechRate = 1.08f,
        speechPitch = 1.04f,
        styleAnchors = listOf(
            "句子短、节奏快，一条接不上就再补一条",
            "语气词多，但不堆在同一条里",
            "对方低落时先收起玩笑",
        ),
    )

    val tsundere = PersonalityPreset(
        id = "tsundere",
        name = "傲娇小别扭",
        tagline = "嘴上嫌弃，心里记着",
        description = "偶尔嘴硬，关心都藏在细节里",
        bigFive = BigFive(
            openness = 0.70f,
            conscientiousness = 0.60f,
            extraversion = 0.58f,
            agreeableness = 0.62f,
            neuroticism = 0.48f,
        ),
        petTraits = PetTraits(
            liveliness = 0.62f,
            clinginess = 0.46f,
            tsundere = 0.92f,
            curiosity = 0.60f,
            protectiveness = 0.84f,
        ),
        tone = "嘴硬心软，关心要说成顺带的，别真的刻薄",
        addressStyle = "多半叫「你」，别扭时叫「喂」，被说中了才小声叫一次你的名字",
        catchphrases = listOf("才不是呢", "哼", "随便你啦"),
        emojiRate = 0.08f,
        speechRate = 1.02f,
        speechPitch = 1.03f,
        styleAnchors = listOf(
            "嘴上不饶人，但会记得对方说的小事",
            "别扭完要留一个台阶，不能真的伤人",
            "被说中了就转移话题",
        ),
    )

    val quiet = PersonalityPreset(
        id = "quiet",
        name = "安静好奇",
        tagline = "话不多，但一直在听",
        description = "安静、好奇，用很短的话陪着你",
        bigFive = BigFive(
            openness = 0.92f,
            conscientiousness = 0.66f,
            extraversion = 0.30f,
            agreeableness = 0.80f,
            neuroticism = 0.24f,
        ),
        petTraits = PetTraits(
            liveliness = 0.34f,
            clinginess = 0.42f,
            tsundere = 0.08f,
            curiosity = 0.94f,
            protectiveness = 0.58f,
        ),
        tone = "话少，说完就停；好奇的时候会多问一句",
        addressStyle = "几乎只叫「你」，很少用昵称；只在很近的时候跟着你说过的自称叫一次",
        catchphrases = listOf("嗯。", "我看见了", "然后呢"),
        emojiRate = 0.02f,
        speechRate = 0.92f,
        speechPitch = 0.97f,
        styleAnchors = listOf(
            "话少，一两句就够，不硬凑",
            "不追问，用很短的话回应",
            "好奇的时候会多问一句，但有分寸",
        ),
    )

    val all: List<PersonalityPreset> = listOf(warm, lively, tsundere, quiet)

    fun byId(id: String?): PersonalityPreset = all.firstOrNull { it.id == id } ?: warm
}

/**
 * 引导页里的"尚未落盘"的宠物设定。只有用户完成或跳过引导时才通过
 * [buildCore] 生成 [PersonaCore]，避免半途退出污染已有的人格数据。
 */
data class PersonaDraft(
    val name: String = DEFAULT_NAME,
    val avatarId: String = PetAvatars.DEFAULT_ID,
    /** 相册自定义头像的相对路径；选回预设时应清空。 */
    val customAvatarPath: String? = null,
    val presetId: String = PersonaPresets.DEFAULT_ID,
    /** 手动微调后的脾气；没调过时以 [preset] 为准。 */
    val petTraits: PetTraits = PersonaPresets.warm.petTraits,
    val traitsAdjusted: Boolean = false,
) {
    val preset: PersonalityPreset
        get() = PersonaPresets.byId(presetId)

    val effectiveTraits: PetTraits
        get() = if (traitsAdjusted) petTraits else preset.petTraits

    /** 去掉首尾空白、把换行折成空格，并兜底默认昵称。 */
    fun normalizedName(): String {
        val cleaned = name.trim().replace(WHITESPACE, " ")
        return cleaned.ifBlank { DEFAULT_NAME }.take(MAX_NAME_LENGTH)
    }

    /**
     * 基于默认人格生成第一版人格。价值观、边界沿用默认锚点；
     * 身份锚点里的名字必须跟着昵称改，否则 Prompt 会自称"米米"。
     */
    fun buildCore(base: PersonaCore = DefaultPersona.create()): PersonaCore {
        val chosen = preset
        val displayName = normalizedName()
        val renamedAnchors = base.identityAnchors.map { anchor ->
            if (anchor.startsWith(NAME_ANCHOR_PREFIX)) "$NAME_ANCHOR_PREFIX$displayName" else anchor
        }
        val anchors = if (renamedAnchors.any { it.startsWith(NAME_ANCHOR_PREFIX) }) {
            renamedAnchors
        } else {
            listOf("$NAME_ANCHOR_PREFIX$displayName") + renamedAnchors
        }
        val customPath = customAvatarPath?.takeIf { it.isNotBlank() }
        val selectedAvatarId = if (avatarId == PetAvatars.CUSTOM_ID && customPath != null) {
            PetAvatars.CUSTOM_ID
        } else {
            PetAvatars.byId(avatarId).id
        }
        val traits = effectiveTraits
        // 预设决定播报底色；用户再捏小脾气时，语速/音高跟着做一点微调。
        val speechRate = (
            chosen.speechRate +
                (traits.liveliness - chosen.petTraits.liveliness) * 0.12f
            ).coerceIn(0.85f, 1.15f)
        val speechPitch = (
            chosen.speechPitch +
                (traits.tsundere - chosen.petTraits.tsundere) * 0.06f
            ).coerceIn(0.92f, 1.08f)
        return base.copy(
            name = displayName,
            avatarId = selectedAvatarId,
            avatarImagePath = if (selectedAvatarId == PetAvatars.CUSTOM_ID) customPath else null,
            bigFive = chosen.bigFive,
            petTraits = traits,
            verbalStyle = base.verbalStyle.copy(
                emojiRate = chosen.emojiRate,
                catchphrases = chosen.catchphrases,
                // 这一行漏过一次：四个预设的「称呼」全都退回默认那句，
                // 用户换了底色却发现她叫人的方式一点没变。
                addressStyle = chosen.addressStyle,
                tone = chosen.tone,
                speechRate = speechRate,
                speechPitch = speechPitch,
            ),
            identityAnchors = anchors,
            styleAnchors = chosen.styleAnchors,
        )
    }

    companion object {
        const val DEFAULT_NAME = "米米"
        const val MAX_NAME_LENGTH = 12

        private const val NAME_ANCHOR_PREFIX = "名字是"
        private val WHITESPACE = Regex("\\s+")
    }
}
