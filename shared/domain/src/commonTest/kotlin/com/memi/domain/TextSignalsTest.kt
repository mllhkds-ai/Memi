package com.memi.domain

import com.memi.domain.model.GrowthStage
import com.memi.domain.text.TextSignals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextSignalsTest {

    @Test
    fun identicalTextHasSimilarityOne() {
        assertEquals(1f, TextSignals.similarity("我喜欢不加糖的美式", "我喜欢不加糖的美式"))
    }

    @Test
    fun relatedTextScoresHigherThanUnrelated() {
        val related = TextSignals.similarity("用户喜欢不加糖的美式", "今天喝了一杯美式")
        val unrelated = TextSignals.similarity("用户喜欢不加糖的美式", "明天要去看牙医")
        assertTrue(related > unrelated)
    }

    @Test
    fun compactKeepsSentenceBoundary() {
        val text = "第一句话。第二句话很长很长很长很长"
        val compacted = TextSignals.compact(text, 8)
        assertTrue(compacted.endsWith("。"))
        assertTrue(compacted.length <= 9)
    }

    @Test
    fun growthStageFollowsIntimacyThresholds() {
        assertEquals(GrowthStage.SEEDLING, GrowthStage.fromIntimacy(0))
        assertEquals(GrowthStage.COMPANION, GrowthStage.fromIntimacy(15))
        assertEquals(GrowthStage.BONDED, GrowthStage.fromIntimacy(45))
        assertEquals(GrowthStage.SOULMATE, GrowthStage.fromIntimacy(80))
    }
}
