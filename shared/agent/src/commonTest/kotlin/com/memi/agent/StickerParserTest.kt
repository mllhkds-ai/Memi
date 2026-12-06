package com.memi.agent

import com.memi.agent.generation.STICKER_OPEN
import com.memi.agent.generation.StickerParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StickerParserTest {

    private fun parse(vararg chunks: String, maxStickers: Int = 1): Pair<String, List<String>> {
        val parser = StickerParser(maxStickers)
        val events = mutableListOf<StickerParser.Event>()
        chunks.forEach { events += parser.feed(it) }
        events += parser.finish()
        val text = events.filterIsInstance<StickerParser.Event.Text>().joinToString("") { it.text }
        val ids = events.filterIsInstance<StickerParser.Event.Sticker>().map { it.id }
        return text to ids
    }

    @Test
    fun plainTextHasNoSticker() {
        val (text, ids) = parse("今天有点累。")

        assertEquals("今天有点累。", text)
        assertTrue(ids.isEmpty())
    }

    @Test
    fun picksUpAStickerAtTheEnd() {
        val (text, ids) = parse("抱抱你。[[s:hug]]")

        assertEquals("抱抱你。", text)
        assertEquals(listOf("hug"), ids)
    }

    @Test
    fun markerNeverLeaksIntoText() {
        val (text, _) = parse("好呀[[s:cheer]]")

        assertTrue(STICKER_OPEN !in text)
        assertEquals("好呀", text)
    }

    @Test
    fun handlesMarkerSplitAcrossChunks() {
        // 流式下标记几乎必然被切开，半截标记不能漏进正文。
        val (text, ids) = parse("抱抱你。[[s:", "hug", "]]")

        assertEquals("抱抱你。", text)
        assertEquals(listOf("hug"), ids)
    }

    @Test
    fun handlesMarkerSplitInsideTheBrackets() {
        val (text, ids) = parse("好呀[[", "s:ok", "]]")

        assertEquals("好呀", text)
        assertEquals(listOf("ok"), ids)
    }

    @Test
    fun dropsIdsOutsideTheCatalog() {
        // 模型会自己编 id：整段吃掉，不留正文也不生成贴纸。
        val (text, ids) = parse("开心！[[s:一只开心的猫猫]]")

        assertEquals("开心！", text)
        assertTrue(ids.isEmpty())
    }

    @Test
    fun keepsOnlyTheFirstStickerWhenMoreThanAllowed() {
        val (text, ids) = parse("好耶[[s:cheer]][[s:hug]]", maxStickers = 1)

        assertEquals("好耶", text)
        assertEquals(listOf("cheer"), ids)
    }

    @Test
    fun zeroBudgetStillSwallowsMarkers() {
        // 这一轮不让贴时标记也要吃掉，否则正文里会留一串乱码。
        val (text, ids) = parse("我在听。[[s:hug]]", maxStickers = 0)

        assertEquals("我在听。", text)
        assertTrue(ids.isEmpty())
    }

    @Test
    fun unfinishedMarkerIsDroppedAtFinish() {
        val (text, ids) = parse("你好[[s:hu")

        assertEquals("你好", text)
        assertTrue(ids.isEmpty())
    }

    @Test
    fun trailingBracketAloneIsNotSwallowed() {
        // 单个 "[" 是正常标点，不能因为可能是半个标记就丢掉。
        val (text, _) = parse("他说[什么")

        assertEquals("他说[什么", text)
    }

    @Test
    fun idIsTrimmedAndLowercased() {
        val (text, ids) = parse("好[[s:  HUG  ]]")

        assertEquals("好", text)
        assertEquals(listOf("hug"), ids)
    }

    @Test
    fun textBeforeAndAfterMarkerIsKept() {
        val (text, ids) = parse("先说一句[[s:hug]]再说一句")

        assertEquals("先说一句再说一句", text)
        assertEquals(listOf("hug"), ids)
    }

    @Test
    fun extractMatchesTheStreamingResult() {
        // 重写路径走非流式版本，两边结果必须一致。
        val streaming = parse("抱抱你。[[s:hug]]")
        val oneShot = StickerParser.extract("抱抱你。[[s:hug]]")

        assertEquals(streaming, oneShot)
    }
}
