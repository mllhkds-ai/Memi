package com.memi.agent.generation

/** 一轮多气泡的分隔符。选一个正常中文里不会出现的形状，减少模型误写的概率。 */
const val BURST_DELIMITER = "[[b]]"

/** 句末标点。软切只看这些，逗号顿号不算——那不是一句话说完了。 */
private val SENTENCE_ENDS = charArrayOf('。', '！', '？', '!', '?', '…', '；', ';', '\n')

/**
 * 流式分隔符解析器。
 *
 * 设计原则：宁可少分一条，也不能丢字。
 * - 分隔符跨 chunk 时用尾缓冲兜住；
 * - 空段直接丢弃，不产生空气泡；
 * - 超过上限后，分隔符当噪声去掉，内容全部并入最后一条；
 * - 解析失败（模型没按格式）时退化成一条完整文本。
 *
 * [softSplit] 打开时多一条退路：模型没吐分隔符，就按句末自己断开。
 * 这是"计划分两条却永远只看到一条"的主要成因——提示词里写了分隔符，
 * 但模型经常忘；有了软切，至少不会一整轮都白计划。
 */
class BurstParser(
    private val maxBubbles: Int = 3,
    private val delimiter: String = BURST_DELIMITER,
    /** 只在本来就打算分多条时打开：单条回复里硬切就是碎嘴。 */
    private val softSplit: Boolean = false,
    /** 软切后第一段至少这么长，免得把"嗯。""好的。"切成一条。 */
    private val softSplitMinChars: Int = 8,
) {

    sealed interface Event {
        data class Delta(val index: Int, val text: String) : Event
        data class BubbleEnd(val index: Int, val text: String) : Event
    }

    private val buffer = StringBuilder()
    private val current = StringBuilder()
    private var index = 0
    private var closed = false
    private var emittedAny = false

    fun feed(chunk: String): List<Event> {
        if (closed || chunk.isEmpty()) return emptyList()
        buffer.append(chunk)
        val events = mutableListOf<Event>()

        while (true) {
            val at = buffer.indexOf(delimiter)
            if (at >= 0) {
                val text = buffer.substring(0, at)
                buffer.delete(0, at + delimiter.length)
                if (index < maxBubbles - 1) {
                    if (text.isNotBlank()) {
                        current.append(text)
                        events += Event.Delta(index, text)
                        events += Event.BubbleEnd(index, current.toString().trim())
                        emittedAny = true
                        index++
                        current.clear()
                    }
                    // 空段：丢掉这个分隔符，继续留在当前气泡里。
                } else {
                    // 已经到上限，后面即使还有分隔符也不再拆。
                    current.append(text)
                    if (text.isNotEmpty()) events += Event.Delta(index, text)
                }
            } else {
                // 末尾可能是半个分隔符，先留着等下一个 chunk。
                val keep = (delimiter.length - 1).coerceAtMost(buffer.length)
                val safeLength = buffer.length - keep
                if (safeLength > 0) {
                    val safe = buffer.substring(0, safeLength)
                    buffer.delete(0, safeLength)
                    append(safe, events)
                }
                break
            }
        }
        return events
    }

    fun finish(): List<Event> {
        if (closed) return emptyList()
        closed = true
        val events = mutableListOf<Event>()

        var rest = buffer.toString()
        buffer.clear()
        // 流断在半个分隔符上时，把残片去掉，不留在正文里。
        val partial = (1 until delimiter.length)
            .map { delimiter.substring(0, it) }
            .filter { rest.endsWith(it) }
            .maxByOrNull { it.length }
        if (partial != null) rest = rest.dropLast(partial.length)

        if (rest.isNotEmpty()) append(rest, events)
        if (current.isNotBlank()) {
            events += Event.BubbleEnd(index, current.toString().trim())
            emittedAny = true
            current.clear()
        }
        return events
    }

    /** 是否真的分出过气泡；没有的话上层按一条处理。 */
    fun splitAnything(): Boolean = emittedAny

    /**
     * 追加一段文本，顺便看看要不要软切。
     *
     * 顺序很重要：切点必须在发 Delta **之前**算好，
     * 否则那半句已经算进上一条了，再切就成了重复。
     */
    private fun append(text: String, events: MutableList<Event>) {
        // 切点是在累计文本上算的，但这一批之前的内容早就作为 Delta 流出去了，
        // 所以只能补发「新到的那一截」，否则同一句话会在气泡里出现两遍。
        val before = current.length
        current.append(text)
        if (!softSplit || index >= maxBubbles - 1) {
            events += Event.Delta(index, text)
            return
        }
        val cut = softCutAt()
        if (cut <= 0) {
            events += Event.Delta(index, text)
            return
        }
        val head = current.substring(0, cut)
        val tail = current.substring(cut)
        if (cut > before) {
            val fresh = head.substring(before)
            if (fresh.isNotEmpty()) events += Event.Delta(index, fresh)
        }
        events += Event.BubbleEnd(index, head.trim())
        emittedAny = true
        index++
        current.clear()
        current.append(tail)
        if (tail.isNotEmpty()) events += Event.Delta(index, tail)
    }

    /**
     * 找软切点：第一句"够长、而且后面还有话"的句末。返回切点下标（含标点），没有返回 -1。
     *
     * 「后面还有话」这个条件很关键：流式下最后一句刚写完时后面是空的，
     * 这时候切会甩出一个永远没有内容的空气泡。等下一段进来再切，
     * 切点自然落在第一句末尾，分出来的两条都像人说的话。
     */
    private fun softCutAt(): Int {
        var cursor = 0
        while (cursor < current.length) {
            val ch = current[cursor]
            cursor++
            if (!SENTENCE_ENDS.contains(ch)) continue
            // 连续标点（"？！""……"）算同一个句末，别切在中间。
            while (cursor < current.length && SENTENCE_ENDS.contains(current[cursor])) cursor++
            if (cursor < softSplitMinChars) continue
            if (cursor >= current.length) return -1
            return cursor
        }
        return -1
    }
}
