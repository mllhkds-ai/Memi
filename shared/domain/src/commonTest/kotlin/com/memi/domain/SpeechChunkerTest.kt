package com.memi.domain

import com.memi.domain.speech.SpeechChunker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechChunkerTest {

    private val longReply = "我在呢。今天过得怎么样？我下午一直在想你说过的那些话，" +
        "觉得你其实比你以为的要稳得多，真的。要不要跟我说说今天最烦的那件事。"

    @Test
    fun splitsLongReplyIntoSeveralSegments() {
        val segments = SpeechChunker.split(longReply, maxChars = 20)

        assertTrue(segments.size >= 3, "长回复应该切成多段，实际 ${segments.size} 段")
        assertTrue(segments.all { it.length <= 20 })
        assertEquals(longReply, segments.joinToString(""))
    }

    @Test
    fun shortReplyStaysAsOneSegment() {
        // 十几字的一句话合成一次就够，不该为了"流式"再拆。
        val segments = SpeechChunker.split("嗯，我在呢。")

        assertEquals(listOf("嗯，我在呢。"), segments)
    }

    @Test
    fun firstSegmentIsShorterThanTheRest() {
        val segments = SpeechChunker.split(longReply, maxChars = 40)

        assertTrue(segments.size >= 2)
        // 首段先出声，后面才敢放长。
        assertTrue(segments.first().length <= 20)
    }

    @Test
    fun breaksOverlongSentenceWithoutPunctuation() {
        val text = "今天".repeat(30)

        val segments = SpeechChunker.split(text, maxChars = 20)

        assertTrue(segments.size >= 3)
        assertTrue(segments.all { it.length <= 20 })
        assertEquals(text, segments.joinToString(""))
    }

    @Test
    fun doesNotDropTextOnSoftBreaks() {
        val text = "我其实一直在想这件事，但是又觉得说出来有点矫情，所以一直没提。"
        val segments = SpeechChunker.split(text, maxChars = 20)

        assertEquals(text, segments.joinToString(""))
        assertTrue(segments.all { it.length <= 20 })
    }

    @Test
    fun capsSegmentCountAndKeepsTail() {
        val text = (1..40).joinToString("") { "第${it}句。" }

        val segments = SpeechChunker.split(text, maxChars = 6)

        assertEquals(SpeechChunker.MAX_SEGMENTS, segments.size)
        assertEquals(text, segments.joinToString(""))
    }

    @Test
    fun blankInputProducesNothing() {
        assertTrue(SpeechChunker.split("   ").isEmpty())
    }

    @Test
    fun firstSegmentStopsAtTheFirstSentenceEnd() {
        // 首段只取到第一个句号：先出声比一次说完重要，
        // 四个字合成出来的速度比攒够一长句快得多。
        val segments = SpeechChunker.split("我在呢。今天过得怎么样？我下午一直在想你说过的那些话。")

        assertEquals("我在呢。", segments.first())
        assertEquals("我在呢。今天过得怎么样？我下午一直在想你说过的那些话。", segments.joinToString(""))
    }

    @Test
    fun stablePrefixIsNullUntilTheFirstSentenceEnds() {
        assertNull(SpeechChunker.stablePrefix("我在"))
        // 逗号不算：这一句还没说完，合成出来也用不上。
        assertNull(SpeechChunker.stablePrefix("我在呢，"))
        assertEquals("我在呢。", SpeechChunker.stablePrefix("我在呢。今天"))
    }

    @Test
    fun stablePrefixMatchesTheFirstSegmentOfTheFinishedText() {
        // 流式预取全靠这条不变量：提前合成的那一段必须和定稿后切出来的首段一模一样，
        // 否则缓存键对不上，预取等于白做一次请求。
        val partials = listOf(
            "我在呢。",
            "我在呢。今天过得怎么样？",
            longReply,
            "今天".repeat(30) + "。后面还有",
        )
        partials.forEach { text ->
            val prefix = SpeechChunker.stablePrefix(text)
            assertNotNull(prefix, "「$text」应该已经有一句完整的了")
            assertEquals(
                SpeechChunker.split(text).first(),
                SpeechChunker.split(prefix).first(),
                "「$prefix」应当命中「$text」的首段",
            )
        }
    }
}
