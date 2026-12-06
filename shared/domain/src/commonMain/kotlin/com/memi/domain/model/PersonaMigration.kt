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
}
