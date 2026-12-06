package com.memi.domain

import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.PersonaCore
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PersonaMigration
import com.memi.domain.model.PersonaPresets
import com.memi.domain.model.PetAvatars
import com.memi.domain.model.speechDelivery
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonaDraftTest {

    @Test
    fun defaultDraftKeepsDefaultPersonaShape() {
        val core = PersonaDraft().buildCore()

        assertEquals(PersonaDraft.DEFAULT_NAME, core.name)
        assertEquals(PetAvatars.DEFAULT_ID, core.avatarId)
        assertTrue(core.identityAnchors.any { it == "名字是米米" })
        assertEquals(DefaultPersona.create().petTraits, core.petTraits)
    }

    @Test
    fun customNameRewritesEveryIdentityAnchor() {
        val core = PersonaDraft(name = "阿团").buildCore()

        assertEquals("阿团", core.name)
        assertTrue(core.identityAnchors.any { it == "名字是阿团" })
        // 不能残留旧名字，否则 Prompt 会同时自称两个名字。
        assertFalse(core.identityAnchors.any { it.contains("米米") })
    }

    @Test
    fun blankNameFallsBackToDefault() {
        assertEquals("米米", PersonaDraft(name = "   ").normalizedName())
    }

    @Test
    fun nameIsTrimmedAndCapped() {
        assertEquals("小满", PersonaDraft(name = "  小满  ").normalizedName())
        assertEquals(
            PersonaDraft.MAX_NAME_LENGTH,
            PersonaDraft(name = "一二三四五六七八九十十一十二十三").normalizedName().length,
        )
    }

    @Test
    fun unknownAvatarFallsBackToDefaultLook() {
        val core = PersonaDraft(avatarId = "not-a-real-avatar").buildCore()

        assertEquals(PetAvatars.DEFAULT_ID, core.avatarId)
    }

    @Test
    fun customAvatarKeepsItsRelativePath() {
        val core = PersonaDraft(
            avatarId = PetAvatars.CUSTOM_ID,
            customAvatarPath = "avatars/avatar_123.jpg",
        ).buildCore()

        assertEquals(PetAvatars.CUSTOM_ID, core.avatarId)
        assertEquals("avatars/avatar_123.jpg", core.avatarImagePath)
    }

    @Test
    fun presetAvatarClearsCustomImagePath() {
        val core = PersonaDraft(
            avatarId = "mint",
            customAvatarPath = "avatars/avatar_123.jpg",
        ).buildCore()

        assertEquals("mint", core.avatarId)
        assertNull(core.avatarImagePath)
    }

    @Test
    fun customAvatarWithoutFileFallsBackToPreset() {
        val core = PersonaDraft(
            avatarId = PetAvatars.CUSTOM_ID,
            customAvatarPath = "   ",
        ).buildCore()

        assertEquals(PetAvatars.DEFAULT_ID, core.avatarId)
        assertNull(core.avatarImagePath)
    }

    @Test
    fun avatarCatalogIsFivePresetsPlusCustom() {
        assertEquals(5, PetAvatars.all.size)
        assertFalse(PetAvatars.all.any { it.id == PetAvatars.CUSTOM_ID })
    }

    @Test
    fun presetChangesPersonalityAndSpeakingStyle() {
        val preset = PersonaPresets.lively
        val core = PersonaDraft(presetId = preset.id).buildCore()

        assertEquals(preset.bigFive, core.bigFive)
        assertEquals(preset.petTraits, core.petTraits)
        assertEquals(preset.tone, core.verbalStyle.tone)
        assertEquals(preset.addressStyle, core.verbalStyle.addressStyle)
        assertEquals(preset.catchphrases, core.verbalStyle.catchphrases)
        assertEquals(preset.styleAnchors, core.styleAnchors)
        assertEquals(preset.speechRate, core.verbalStyle.speechRate)
        assertEquals(preset.speechPitch, core.verbalStyle.speechPitch)
    }

    @Test
    fun legacyDefaultAddressStyleIsRepairedFromTheChosenPreset() {
        // 早期版本漏拷了「称呼」，已经落盘的人格还是旧默认值。
        // 靠口头禅能认出当初选的是哪一档，把称呼补回去。
        val legacy = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(
                catchphrases = PersonaPresets.tsundere.catchphrases,
                addressStyle = "直接称呼“你”，熟了之后偶尔叫“小家伙”，不刻意卖萌",
            ),
        )

        val repaired = PersonaMigration.repairLegacyAddressStyle(legacy)

        assertEquals(PersonaPresets.tsundere.addressStyle, repaired.verbalStyle.addressStyle)
    }

    @Test
    fun repairLeavesAnAlreadyCorrectOrHandEditedAddressAlone() {
        val alreadyRight = PersonaDraft(presetId = PersonaPresets.lively.id).buildCore()
        assertEquals(alreadyRight, PersonaMigration.repairLegacyAddressStyle(alreadyRight))

        val handEdited = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(
                addressStyle = "叫我老板",
            ),
        )
        assertEquals(handEdited, PersonaMigration.repairLegacyAddressStyle(handEdited))
    }

    @Test
    fun everyPresetAddressesYouDifferently() {
        // 「称呼」是最容易被漏掉的一项：漏了以后四个底色都叫同一句，
        // 用户换预设只会觉得"语气变了点，别的没差"。
        val styles = PersonaPresets.all.map { PersonaDraft(presetId = it.id).buildCore() }
        assertEquals(
            PersonaPresets.all.size,
            styles.map { it.verbalStyle.addressStyle }.distinct().size,
            "四个预设的称呼必须各不相同",
        )
    }

    @Test
    fun adjustedTraitsNudgeTheSpeechDelivery() {
        val preset = PersonaPresets.lively
        val adjusted = preset.petTraits.copy(liveliness = 0.1f, tsundere = 0.9f)
        val core = PersonaDraft(
            presetId = preset.id,
            petTraits = adjusted,
            traitsAdjusted = true,
        ).buildCore()

        assertTrue(core.verbalStyle.speechRate < preset.speechRate)
        assertTrue(core.verbalStyle.speechPitch > preset.speechPitch)
    }

    @Test
    fun legacyPersonaStillGetsPersonalityAwareSpeechDelivery() {
        val legacyStyle = DefaultPersona.create().verbalStyle.copy(
            speechRate = 1f,
            speechPitch = 1f,
        )
        val delivery = DefaultPersona.create().copy(verbalStyle = legacyStyle).speechDelivery()

        assertTrue(delivery.rate != 1f)
        assertTrue(delivery.rate in 0.88f..1.12f)
        assertTrue(delivery.pitch in 0.94f..1.06f)
    }

    @Test
    fun adjustedTraitsOverrideThePreset() {
        val preset = PersonaPresets.warm
        val adjusted = preset.petTraits.copy(liveliness = 0.1f, tsundere = 0.95f)
        val core = PersonaDraft(
            presetId = preset.id,
            petTraits = adjusted,
            traitsAdjusted = true,
        ).buildCore()

        assertEquals(adjusted, core.petTraits)
    }

    @Test
    fun buildingOnExistingPersonaKeepsItsSlowVariables() {
        val base = DefaultPersona.create().copy(
            values = listOf("只属于我们的价值观"),
            version = 4,
        )
        val core = PersonaDraft(name = "阿团").buildCore(base)

        assertEquals("阿团", core.name)
        assertEquals(base.values, core.values)
        assertEquals(base.boundaries, core.boundaries)
        assertEquals(4, core.version)
    }

    @Test
    fun legacyPayloadWithoutAvatarDecodesWithDefaultLook() {
        // 旧版本的 persona JSON 没有 avatarId；升级后必须回落到默认头像，而不是解码失败。
        val json = Json {
            encodeDefaults = false
            ignoreUnknownKeys = true
        }
        val payload = json.encodeToString(PersonaCore.serializer(), DefaultPersona.create())
        assertFalse(payload.contains("avatarId"))

        val decoded = json.decodeFromString(PersonaCore.serializer(), payload)
        assertEquals(PetAvatars.DEFAULT_ID, decoded.avatarId)
        assertNull(decoded.avatarImagePath)
    }

    @Test
    fun warmPresetStaysInSyncWithDefaultPersona() {
        val default = DefaultPersona.create()
        val warm = PersonaPresets.warm

        assertEquals(default.bigFive, warm.bigFive)
        assertEquals(default.petTraits, warm.petTraits)
        assertEquals(default.verbalStyle.tone, warm.tone)
        assertEquals(default.verbalStyle.addressStyle, warm.addressStyle)
        assertEquals(default.verbalStyle.catchphrases, warm.catchphrases)
        assertEquals(default.styleAnchors, warm.styleAnchors)
        assertEquals(default.verbalStyle.speechRate, warm.speechRate)
        assertEquals(default.verbalStyle.speechPitch, warm.speechPitch)
    }

    // ---------- 旧语气：形容词式人设要能换掉 ----------

    @Test
    fun legacyAdjectiveToneIsRefreshedToTheNewWording() {
        // 老版本落盘的是「轻快、爱接梗……」。不改的话，老用户永远停在形容词式人设上，
        // 换预设、改 PromptBuilder 都跟他没关系。
        val legacy = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(
                tone = "轻快、爱接梗，偶尔皮一下，但会看场合",
                catchphrases = PersonaPresets.lively.catchphrases,
            ),
            styleAnchors = listOf(
                "句子短、节奏快，偶尔连着说两句",
                "爱用语气词，但不刷屏",
                "对方低落时先收起玩笑",
            ),
        )

        val refreshed = PersonaMigration.refreshLegacyVoice(legacy)

        assertEquals(PersonaPresets.lively.tone, refreshed.verbalStyle.tone)
        assertEquals(PersonaPresets.lively.styleAnchors, refreshed.styleAnchors)
    }

    @Test
    fun refreshIsIdempotent() {
        val legacy = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(
                tone = "温柔、松弛、有点俏皮，不说教，不端着",
            ),
        )

        val once = PersonaMigration.refreshLegacyVoice(legacy)
        assertEquals(once, PersonaMigration.refreshLegacyVoice(once))
        assertEquals(once, PersonaMigration.repairAll(once))
    }

    @Test
    fun handEditedToneIsLeftAlone() {
        val handEdited = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(tone = "像个老大爷一样说话"),
        )

        assertEquals(handEdited, PersonaMigration.refreshLegacyVoice(handEdited))
    }

    @Test
    fun handEditedStyleAnchorsSurviveTheToneRefresh() {
        // 语气还是旧的、风格已经自己改过：只换语气，别把用户写的风格一起冲掉。
        val mixed = DefaultPersona.create().copy(
            verbalStyle = DefaultPersona.create().verbalStyle.copy(
                tone = "温柔、松弛、有点俏皮，不说教，不端着",
            ),
            styleAnchors = listOf("我自己写的风格"),
        )

        val refreshed = PersonaMigration.refreshLegacyVoice(mixed)

        assertEquals(PersonaPresets.warm.tone, refreshed.verbalStyle.tone)
        assertEquals(listOf("我自己写的风格"), refreshed.styleAnchors)
    }
}
