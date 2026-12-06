package com.memi.domain.speech

/**
 * 把一段回复切成可以"边合成边播"的小段。
 *
 * 为什么不整段合成：TTS 接口一次返回整段 WAV，长回复要等好几秒才出声，
 * 用户会以为没反应。切成小段之后，第一段合成完就能开播，
 * 后面的段在播第一段的同时并发合成。
 *
 * 两条硬约束：
 * - 一个字符都不能丢，join 回去必须和原文一致；
 * - 宁可多切一刀，也不能把一句话从中间断开（除非它本身就超长）。
 */
object SpeechChunker {

    /** 单段上限。24 kHz 单声道下，40 字大约 5~7 秒，合成延迟可控。 */
    const val MAX_SEGMENT_CHARS = 40

    /**
     * 段数上限。一段回复最多 12 次合成请求，
     * 再多就合并尾部——不能让一句超长的话打出几十个请求。
     */
    const val MAX_SEGMENTS = 12

    /** 硬断句：这几类标点后面一定可以停。 */
    private val HARD_BREAKS = charArrayOf('。', '！', '？', '!', '?', '；', ';', '…', '\n')

    /** 软断句：只在当前段已经攒了一半以上时才用，避免把"但是，我觉得"切成两段。 */
    private val SOFT_BREAKS = charArrayOf('，', ',', '、', '：', ':')

    fun split(text: String, maxChars: Int = MAX_SEGMENT_CHARS): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val limit = maxChars.coerceAtLeast(4)

        // 第一步：按标点切成不超过 limit 的碎片。
        val pieces = mutableListOf<String>()
        val buffer = StringBuilder()
        for (ch in trimmed) {
            buffer.append(ch)
            when {
                ch in HARD_BREAKS -> {
                    pieces += buffer.toString()
                    buffer.clear()
                }
                ch in SOFT_BREAKS && buffer.length >= limit / 2 -> {
                    pieces += buffer.toString()
                    buffer.clear()
                }
                buffer.length >= limit -> {
                    pieces += buffer.toString()
                    buffer.clear()
                }
            }
        }
        if (buffer.isNotEmpty()) pieces += buffer.toString()

        // 第二步：首段单独处理——碰到第一个硬断句就停。
        // 先出声比一次说完重要："我在呢。"四个字合成出来的速度，
        // 比攒够二十字再发快得多；剩下的在播这四字的时候已经合成好了。
        // 顺带让首段变得可预测：只要句号出现了，这一段就不会再变，
        // 流式预取才能提前把它发出去。
        val first = StringBuilder()
        var cursor = 0
        while (cursor < pieces.size) {
            val piece = pieces[cursor]
            if (first.isNotEmpty() && first.length + piece.length > limit) break
            first.append(piece)
            cursor++
            if (piece.lastOrNull()?.let { it in HARD_BREAKS } == true) break
        }

        // 第三步：其余碎片合并到 limit，减少请求次数。
        val merged = mutableListOf<String>()
        val current = StringBuilder()
        for (index in cursor until pieces.size) {
            val piece = pieces[index]
            if (current.isEmpty()) {
                current.append(piece)
                continue
            }
            if (current.length >= limit || current.length + piece.length > limit) {
                merged += current.toString()
                current.clear()
                current.append(piece)
            } else {
                current.append(piece)
            }
        }
        if (current.isNotEmpty()) merged += current.toString()

        val cleaned = (listOf(first.toString()) + merged).map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.size <= MAX_SEGMENTS) return cleaned

        // 超上限：前面的照常播，尾部并成一段。
        val head = cleaned.take(MAX_SEGMENTS - 1)
        val tail = cleaned.drop(MAX_SEGMENTS - 1).joinToString("")
        return head + tail
    }

    /**
     * 流式播报用：取到第一个硬断句为止的前缀（含标点）。
     *
     * 还没出现句号就返回 null——这句话没说完，合成出来也用不上。
     * 一旦拿到，它就和"整条回复定稿后切出来的首段"完全一致，
     * 所以提前合成的音频在气泡落地时能直接命中。
     */
    fun stablePrefix(text: String): String? {
        val cut = text.indexOfFirst { it in HARD_BREAKS }
        if (cut < 0) return null
        return text.substring(0, cut + 1).trim().ifEmpty { null }
    }
}
