package com.memi.domain.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * 播报预取。
 *
 * TTS 是一次网络往返。等气泡落地才开始合成，第一句永远要先空等一段——
 * 这正是"开了自动播报还是觉得慢"的来源。
 *
 * 这里做四件事：
 * 1. 文字还在往外流的时候，把握已经定下来的首句先发出去（[warmFromStreaming]）；
 * 2. 一条消息刚入队就把前几段发出去，不用等轮到它（[warm]）；
 * 3. 真正要播时先查手上有没有现成的（[take]）；
 * 4. 合成前后各查一次 [TtsCache]：命中就不发请求，没命中就把结果存下来。
 *
 * 内存队列按"要朗读的那一段文字"做键。[SpeechChunker] 的切法是确定的，
 * 同一段文字重新算出来的键一定一样，所以流式阶段的预取在落地时能命中。
 * 预取失败不抛给用户：[take] 把失败的 Result 原样交回，由调用方决定跳过还是重试。
 *
 * 内存队列和磁盘缓存的分工：[clear] 只在"打断、换一轮、关掉自动播报"时清内存，
 * 磁盘那层不受影响——用户过两天再点同一条回复，仍然是一次磁盘读，不是一次网络请求。
 */
class SpeechPrefetcher(
    private val tts: TextToSpeech,
    private val scope: CoroutineScope,
    private val voice: String = TtsVoice.DEFAULT,
    private val cache: TtsCache? = null,
    private val capacity: Int = DEFAULT_CAPACITY,
) {

    // 调用方都在同一个调度器上（ViewModel 的主线程 / 测试的 TestScope），不需要额外同步。
    private val pending = LinkedHashMap<String, Deferred<Result<ByteArray>>>()

    /** 流式阶段：这一句已经定下来了，先送去合成。没出现句号就什么都不做。 */
    fun warmFromStreaming(partial: String) {
        val prefix = SpeechChunker.stablePrefix(partial) ?: return
        SpeechChunker.split(prefix).firstOrNull()?.let(::warm)
    }

    /** 把一段文字排进预取队列；已经在队列里的不重复发。 */
    fun warm(text: String) {
        val key = text.trim()
        if (key.isEmpty() || pending.containsKey(key)) return
        evictIfNeeded()
        pending[key] = scope.async { load(key) }
    }

    /** 要播了：有预取就直接取，没有就现合成（同样先查缓存）。 */
    suspend fun take(text: String): Result<ByteArray> {
        val key = text.trim()
        val ready = pending.remove(key) ?: return load(key)
        return ready.await()
    }

    /** 打断、换一轮、关掉自动播报：手上待播的都作废。磁盘缓存不动。 */
    fun clear() {
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    /**
     * 取一段音频：缓存 → 网络。
     *
     * 这里不对 [TtsCache.put] 做异常兜底：按契约，实现自己吞掉写入失败。
     * 在这层包 runCatching 反而会把 CancellationException 一起吞掉——
     * 用户点了停止却还在后台写文件。
     */
    private suspend fun load(key: String): Result<ByteArray> {
        cache?.get(key, voice)?.let { return Result.success(it) }
        val result = tts.synthesize(key, voice)
        result.getOrNull()?.let { wav -> cache?.put(key, voice, wav) }
        return result
    }

    private fun evictIfNeeded() {
        // 按插入顺序淘汰最老的：正常对话里待播的段远少于容量，
        // 走到这里基本是用户在快速连发、前面那些已经没人要了。
        while (pending.size >= capacity) {
            val oldest = pending.keys.firstOrNull() ?: return
            pending.remove(oldest)?.cancel()
        }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 16
    }
}
