package com.memi.agent.generation

import com.memi.domain.model.Stickers

/** 贴纸标记的开头。形状与 [BURST_DELIMITER] 同一族，正常中文里不会出现。 */
const val STICKER_OPEN = "[[s:"

/** 贴纸标记的结尾。提示词里要写出完整标记，所以和开头一样对外可见。 */
const val STICKER_CLOSE = "]]"

/**
 * 流式贴纸标记解析器。
 *
 * 模型想发贴纸时会在正文后面写 `[[s:hug]]` 这样的标记。这里把它从正文里摘出来，
 * 变成一个独立事件，交给上层落成一条贴纸消息。
 *
 * 两条铁律：
 * - **标记不能漏进正文**。跨 chunk 时用尾缓冲兜住半截标记，`finish()` 时把没闭合的残片丢掉。
 * - **表外的 id 直接丢**。模型偶尔会自己编一个「[[s:开心的猫猫]]」，这种标记整段吃掉，
 *   既不留正文（会显示成一串乱码），也不生成贴纸（界面画不出来）。
 *
 * 超出 [maxStickers] 之后的标记同样只丢弃、不报错：这一轮不让贴就是不让贴。
 */
class StickerParser(
    private val maxStickers: Int = 1,
) {

    sealed interface Event {
        data class Text(val text: String) : Event
        data class Sticker(val id: String) : Event
    }

    private val buffer = StringBuilder()
    private var closed = false
    private var emitted = 0

    fun feed(chunk: String): List<Event> {
        if (closed || chunk.isEmpty()) return emptyList()
        buffer.append(chunk)
        val events = mutableListOf<Event>()

        while (true) {
            val open = buffer.indexOf(STICKER_OPEN)
            if (open < 0) {
                // 末尾可能是半个开标记，先留着等下一个 chunk。
                val safe = buffer.length - partialTailLength()
                if (safe > 0) {
                    events += Event.Text(buffer.substring(0, safe))
                    buffer.delete(0, safe)
                }
                break
            }
            val close = buffer.indexOf(STICKER_CLOSE, open + STICKER_OPEN.length)
            if (close < 0) {
                // 标记还没闭合：它前面的正文可以先发出去，标记本身留着。
                if (open > 0) {
                    events += Event.Text(buffer.substring(0, open))
                    buffer.delete(0, open)
                }
                break
            }
            if (open > 0) events += Event.Text(buffer.substring(0, open))
            val id = buffer.substring(open + STICKER_OPEN.length, close).trim().lowercase()
            buffer.delete(0, close + STICKER_CLOSE.length)
            if (emitted < maxStickers && Stickers.isValid(id)) {
                emitted++
                events += Event.Sticker(id)
            }
        }
        return events
    }

    fun finish(): List<Event> {
        if (closed) return emptyList()
        closed = true
        val rest = buffer.toString()
        buffer.clear()
        // 流断在半个标记上：残片丢掉，不留在正文里。
        val cut = rest.indexOf(STICKER_OPEN)
        val text = if (cut >= 0) rest.substring(0, cut) else rest
        return if (text.isEmpty()) emptyList() else listOf(Event.Text(text))
    }

    /** 末尾有几个字符可能是 [STICKER_OPEN] 的前缀。 */
    private fun partialTailLength(): Int {
        val max = minOf(STICKER_OPEN.length - 1, buffer.length)
        for (len in max downTo 1) {
            val tail = buffer.substring(buffer.length - len)
            if (tail == STICKER_OPEN.substring(0, len)) return len
        }
        return 0
    }

    companion object {
        /**
         * 非流式版本：把一段完整文本里的贴纸标记摘出来。
         * 用于校验失败后的重写文本——那一段不经过流式解析。
         */
        fun extract(text: String, maxStickers: Int = 1): Pair<String, List<String>> {
            val parser = StickerParser(maxStickers)
            val events = parser.feed(text) + parser.finish()
            val clean = events.filterIsInstance<Event.Text>().joinToString("") { it.text }
            val ids = events.filterIsInstance<Event.Sticker>().map { it.id }
            return clean to ids
        }
    }
}
