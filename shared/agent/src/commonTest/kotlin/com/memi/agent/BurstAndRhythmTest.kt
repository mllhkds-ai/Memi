package com.memi.agent

import com.memi.agent.generation.BurstParser
import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.SafetyRisk
import com.memi.agent.planning.ReplyRhythmPlanner
import com.memi.agent.planning.RhythmSignals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BurstAndRhythmTest {

    // ---------- 节奏决策 ----------

    @Test
    fun rhythmLocksToOneForSafetyAndTools() {
        assertEquals(1, ReplyRhythmPlanner.bubbles(RhythmSignals(risk = SafetyRisk.SELF_HARM)))
        assertEquals(1, ReplyRhythmPlanner.bubbles(RhythmSignals(hasToolOutcome = true)))
        assertEquals(1, ReplyRhythmPlanner.bubbles(RhythmSignals(previousUserMessagesWithin10s = 1)))
        assertEquals(1, ReplyRhythmPlanner.bubbles(RhythmSignals(intent = Intent.GREETING)))
        assertEquals(1, ReplyRhythmPlanner.bubbles(RhythmSignals(intent = Intent.FAREWELL)))
    }

    @Test
    fun rhythmSplitsForStrongNegativeEmotion() {
        assertEquals(
            2,
            ReplyRhythmPlanner.bubbles(
                RhythmSignals(emotion = Emotion.SADNESS, emotionIntensity = 0.7f, textLength = 30),
            ),
        )
        assertEquals(
            3,
            ReplyRhythmPlanner.bubbles(
                RhythmSignals(emotion = Emotion.ANXIETY, emotionIntensity = 0.9f, textLength = 80),
            ),
        )
    }

    @Test
    fun rhythmSplitsForJoyAndImages() {
        assertEquals(
            2,
            ReplyRhythmPlanner.bubbles(
                RhythmSignals(emotion = Emotion.JOY, emotionIntensity = 0.8f),
            ),
        )
        assertEquals(2, ReplyRhythmPlanner.bubbles(RhythmSignals(hasImage = true)))
    }

    @Test
    fun rhythmSplitsForLongMessagesBetweenCloseOnes() {
        assertEquals(
            2,
            ReplyRhythmPlanner.bubbles(
                RhythmSignals(intimacy = 60, textLength = 50),
            ),
        )
        // 关系还远 + 只是中等长度：基线一条，也不该被抖动补成两条。
        assertEquals(
            1,
            ReplyRhythmPlanner.bubbles(
                RhythmSignals(intimacy = 10, textLength = 50),
                variance = { NEUTRAL_VARIANCE },
            ),
        )
    }

    @Test
    fun rhythmSplitsForLongMessagesEvenWithoutCloseness() {
        // 对方写了一长段，回两条不算多——这是日常里最常见的一次连发。
        assertEquals(
            2,
            ReplyRhythmPlanner.bubbles(RhythmSignals(intimacy = 0, textLength = 70)),
        )
    }

    @Test
    fun rhythmOccasionallyAddsASecondBubble() {
        // 基线一条时，小概率"想起来再补一句"；但短句不该被补。
        assertEquals(
            2,
            ReplyRhythmPlanner.bubbles(RhythmSignals(textLength = 30), variance = { 0f }),
        )
        assertEquals(
            1,
            ReplyRhythmPlanner.bubbles(RhythmSignals(textLength = 10), variance = { 0f }),
        )
        assertEquals(
            1,
            ReplyRhythmPlanner.bubbles(RhythmSignals(textLength = 30), variance = { 0.9f }),
        )
    }

    // ---------- 分隔符解析 ----------

    private fun parse(vararg chunks: String): List<String> {
        val parser = BurstParser()
        val events = mutableListOf<BurstParser.Event>()
        chunks.forEach { events += parser.feed(it) }
        events += parser.finish()
        return events.filterIsInstance<BurstParser.Event.BubbleEnd>().map { it.text }
    }

    @Test
    fun withoutDelimiterFallsBackToSingleBubble() {
        assertEquals(listOf("今天有点累。"), parse("今天有点累。"))
    }

    @Test
    fun splitsTwoBubbles() {
        assertEquals(listOf("真的吗", "快讲讲"), parse("真的吗[[b]]快讲讲"))
    }

    @Test
    fun handlesDelimiterAcrossChunks() {
        assertEquals(listOf("第一句", "第二句"), parse("第一句[[b", "]]第二句"))
    }

    @Test
    fun splitsThreeBubbles() {
        assertEquals(
            listOf("先接住", "再说事", "最后问一句"),
            parse("先接住[[b]]再说事[[b]]最后问一句"),
        )
    }

    @Test
    fun mergesExtraBubblesIntoTheLastOne() {
        assertEquals(
            listOf("a", "b", "cd"),
            parse("a[[b]]b[[b]]c[[b]]d"),
        )
    }

    @Test
    fun dropsLeadingDelimiter() {
        assertEquals(listOf("你好"), parse("[[b]]你好"))
    }

    @Test
    fun trailingDelimiterDoesNotCreateEmptyBubble() {
        assertEquals(listOf("你好"), parse("你好[[b]]"))
    }

    @Test
    fun dropsBlankSegment() {
        assertEquals(listOf("a", "b"), parse("a[[b]][[b]]b"))
    }

    @Test
    fun stripsPartialDelimiterAtEnd() {
        assertEquals(listOf("你好"), parse("你好[["))
    }

    @Test
    fun deltasMatchBubbleText() {
        val parser = BurstParser()
        val events = mutableListOf<BurstParser.Event>()
        events += parser.feed("一[[b")
        events += parser.feed("]]二")
        events += parser.finish()

        val deltaByIndex = events.filterIsInstance<BurstParser.Event.Delta>()
            .groupBy({ it.index }, { it.text })
            .mapValues { it.value.joinToString("") }
        val bubbleByIndex = events.filterIsInstance<BurstParser.Event.BubbleEnd>()
            .associate { it.index to it.text }

        assertEquals(bubbleByIndex, deltaByIndex)
    }

    @Test
    fun keepsChinesePunctuation() {
        val bubbles = parse("真的假的？[[b]]快跟我说说！")
        assertEquals(listOf("真的假的？", "快跟我说说！"), bubbles)
        assertTrue(bubbles.all { it.isNotBlank() })
    }

    // ---------- 软切：模型忘了写分隔符时的退路 ----------

    private fun softParse(vararg chunks: String): List<String> {
        val parser = BurstParser(maxBubbles = 2, softSplit = true)
        val events = mutableListOf<BurstParser.Event>()
        chunks.forEach { events += parser.feed(it) }
        events += parser.finish()
        return events.filterIsInstance<BurstParser.Event.BubbleEnd>().map { it.text }
    }

    @Test
    fun softSplitCutsAtTheFirstSentenceThatHasMoreAfterIt() {
        assertEquals(
            listOf("听起来真的很难受。", "要不要跟我说说？"),
            softParse("听起来真的很难受。", "要不要跟我说说？"),
        )
    }

    @Test
    fun softSplitKeepsDeltasConsistentWithBubbles() {
        // 切点是在累计文本上算的，补发时只能发新到的那一截，否则同一句会出现两遍。
        val parser = BurstParser(maxBubbles = 2, softSplit = true)
        val events = mutableListOf<BurstParser.Event>()
        events += parser.feed("听起来真的很难受。")
        events += parser.feed("要不要跟我说说？")
        events += parser.finish()

        val deltaByIndex = events.filterIsInstance<BurstParser.Event.Delta>()
            .groupBy({ it.index }, { it.text })
            .mapValues { it.value.joinToString("") }
        val bubbleByIndex = events.filterIsInstance<BurstParser.Event.BubbleEnd>()
            .associate { it.index to it.text }

        assertEquals(bubbleByIndex, deltaByIndex)
    }

    @Test
    fun softSplitIsOffByDefault() {
        // 单条回复里硬切就是碎嘴：默认必须还是整段一条。
        val bubbles = parse("听起来真的很难受。要不要跟我说说？")
        assertEquals(1, bubbles.size)
    }

    @Test
    fun softSplitIgnoresShortFirstSentence() {
        // "好。" 这种短句不该单独成条，会等后面够长了再切。
        val bubbles = softParse("好。今天真的有点累，我先去躺一会儿。")
        assertEquals(listOf("好。今天真的有点累，我先去躺一会儿。"), bubbles)
    }
}
