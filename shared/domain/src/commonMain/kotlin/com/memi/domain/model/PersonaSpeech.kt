package com.memi.domain.model

/** TTS 播报参数。音色由 [com.memi.domain.speech.TtsVoice] 固定，这里只调语速和音高。 */
data class SpeechDelivery(
    val rate: Float,
    val pitch: Float,
)

/**
 * 读出人格对应的播报参数。
 *
 * 新人格会直接带上引导页算好的 speechRate / speechPitch；
 * 旧版本人格这两个字段缺失（默认 1.0），按现有脾气推导，
 * 这样升级后也不会突然变成没有性格差异的播报。
 */
fun PersonaCore.speechDelivery(): SpeechDelivery {
    val storedRate = verbalStyle.speechRate
    val storedPitch = verbalStyle.speechPitch
    if (storedRate != 1f || storedPitch != 1f) {
        return SpeechDelivery(
            rate = storedRate.coerceIn(0.75f, 1.25f),
            pitch = storedPitch.coerceIn(0.85f, 1.15f),
        )
    }
    return SpeechDelivery(
        rate = (0.94f + petTraits.liveliness * 0.12f).coerceIn(0.88f, 1.12f),
        pitch = (0.96f + petTraits.tsundere * 0.04f + petTraits.liveliness * 0.03f)
            .coerceIn(0.94f, 1.06f),
    )
}
