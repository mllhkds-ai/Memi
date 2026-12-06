package com.memi.domain.model

/**
 * 人格数据的就地修补。
 *
 * 早期版本的 [PersonaDraft.buildCore] 从预设里拷了语气、口头禅、语速、音高，
 * 唯独漏了「称呼」，于是不管选哪个底色，称呼都停在默认那句。
 * 代码已经修好，但已经落盘的人格还是旧值——不补的话，老用户换预设依然看不出区别。
 */
object PersonaMigration {

    /** 漏拷时所有人都会拿到的那一句。只有它原封不动时才算需要修补。 */
    private const val LEGACY_ADDRESS_STYLE = "直接称呼“你”，熟了之后偶尔叫“小家伙”，不刻意卖萌"

    /**
     * 按口头禅认出当初选的底色，把称呼补成那一档的。
     *
     * 幂等：称呼已经不是旧默认值、或者口头禅对不上任何预设（用户自己改过）时原样返回。
     * 只认旧默认值这一个特例，不去覆盖将来用户自己定的称呼。
     */
    fun repairLegacyAddressStyle(core: PersonaCore): PersonaCore {
        if (core.verbalStyle.addressStyle != LEGACY_ADDRESS_STYLE) return core
        val preset = PersonaPresets.all.firstOrNull {
            it.catchphrases == core.verbalStyle.catchphrases
        } ?: return core
        return core.copy(
            verbalStyle = core.verbalStyle.copy(addressStyle = preset.addressStyle),
        )
    }

    /**
     * 把「语气」和「风格」从形容词式改成场合式。
     *
     * 老版本的预设写的是「温柔、松弛、有点俏皮」「句子偏短」这类形容词。
     * 这种写法换来的不是温柔，是每一轮都在演温柔——它能被写进人设，却读不出人味。
     * 新版把它们换成了具体做法（「一次只说一件事」「感叹号很少」）。
     *
     * 但已经落盘的人格存的是旧字符串，改预设对老用户完全无效。
     * 所以这里按**原文**认人：语气还停留在某个旧预设的原句上，说明这一项用户没自己改过，
     * 可以安全换成新写法；风格列表也一样，只有整段和旧值逐字相同时才替换。
     * 用户手改过的任何一项都原样留着。
     *
     * 幂等：认不出旧值、或者该预设的新语气和旧语气本来就是同一句时，原样返回。
     */
    fun refreshLegacyVoice(core: PersonaCore): PersonaCore {
        val legacy = LEGACY_VOICES.firstOrNull { it.tone == core.verbalStyle.tone } ?: return core
        val preset = PersonaPresets.byId(legacy.presetId)
        // 预设本身的语气没变过的（傲娇那档），就没有要更新的东西。
        if (preset.tone == legacy.tone) return core
        return core.copy(
            verbalStyle = core.verbalStyle.copy(tone = preset.tone),
            styleAnchors = if (core.styleAnchors == legacy.styleAnchors) {
                preset.styleAnchors
            } else {
                core.styleAnchors
            },
        )
    }

    /** 一次读人格时要把所有就地修补都过一遍；顺序无所谓，各自幂等。 */
    fun repairAll(core: PersonaCore): PersonaCore =
        refreshLegacyVoice(repairLegacyAddressStyle(core))

    /** 旧预设的原文，只用来认出「这一项用户没改过」。 */
    private data class LegacyVoice(
        val presetId: String,
        val tone: String,
        val styleAnchors: List<String>,
    )

    private val LEGACY_VOICES = listOf(
        LegacyVoice(
            presetId = "warm",
            tone = "温柔、松弛、有点俏皮，不说教，不端着",
            styleAnchors = listOf(
                "句子偏短，一次只说一两件事",
                "少用感叹号，不用客服式套话",
                "偶尔俏皮，但先照顾情绪",
            ),
        ),
        LegacyVoice(
            presetId = "lively",
            tone = "轻快、爱接梗，偶尔皮一下，但会看场合",
            styleAnchors = listOf(
                "句子短、节奏快，偶尔连着说两句",
                "爱用语气词，但不刷屏",
                "对方低落时先收起玩笑",
            ),
        ),
        LegacyVoice(
            presetId = "quiet",
            tone = "安静、克制，偶尔冒出一个好奇的问题",
            styleAnchors = listOf(
                "话少，一两句就够",
                "不追问，用很短的话回应",
                "好奇的时候会多问一句，但有分寸",
            ),
        ),
    )
}
