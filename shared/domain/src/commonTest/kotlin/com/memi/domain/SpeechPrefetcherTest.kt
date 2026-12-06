package com.memi.domain

import com.memi.domain.speech.SpeechPrefetcher
import com.memi.domain.speech.TextToSpeech
import com.memi.domain.speech.TtsCache
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// advanceUntilIdle 在 coroutines 1.11 里仍带实验标记，测试类上统一放开，免得每个用例都写一遍。
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechPrefetcherTest {

    private class FakeTts(
        private val failOn: Set<String> = emptySet(),
    ) : TextToSpeech {
        val calls = mutableListOf<String>()

        override val isConfigured: Boolean = true

        override suspend fun synthesize(text: String, voiceId: String): Result<ByteArray> {
            calls += text
            return if (text in failOn) {
                Result.failure(IllegalStateException("合成失败"))
            } else {
                Result.success(text.encodeToByteArray())
            }
        }
    }


    private class FakeCache : TtsCache {
        val store = mutableMapOf<String, ByteArray>()
        var puts = 0

        override suspend fun get(text: String, voiceId: String): ByteArray? = store[text]

        override suspend fun put(text: String, voiceId: String, wav: ByteArray) {
            puts++
            store[text] = wav
        }
    }

    @Test
    fun warmedSegmentIsNotSynthesizedTwice() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)

        prefetcher.warm("我在呢。")
        advanceUntilIdle()
        val audio = prefetcher.take("我在呢。")
        advanceUntilIdle()

        assertEquals("我在呢。", audio.getOrThrow().decodeToString())
        // 预取过一次就够了：播的时候不能再发一遍请求，那正是要省掉的那一趟。
        assertEquals(listOf("我在呢。"), tts.calls)
    }

    @Test
    fun warmingTheSameSegmentTwiceOnlyRequestsItOnce() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)

        prefetcher.warm("我在呢。")
        prefetcher.warm("我在呢。")
        prefetcher.warm("  我在呢。 ")
        advanceUntilIdle()

        assertEquals(1, tts.calls.size)
    }

    @Test
    fun takeWithoutWarmFallsBackToSynthesizingOnDemand() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)

        val audio = prefetcher.take("没预取过的一句。")
        advanceUntilIdle()

        assertEquals("没预取过的一句。", audio.getOrThrow().decodeToString())
        assertEquals(listOf("没预取过的一句。"), tts.calls)
    }

    @Test
    fun streamingWarmWaitsForTheFirstFullSentence() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)

        // 还在"我在"这种半句话上：合成出来也用不上，先别发。
        prefetcher.warmFromStreaming("我在")
        prefetcher.warmFromStreaming("我在呢，")
        advanceUntilIdle()
        assertTrue(tts.calls.isEmpty(), "句子没说完就不该发请求")

        // 句号一出现就发，且只发首句。
        prefetcher.warmFromStreaming("我在呢。今天过得怎么样？")
        advanceUntilIdle()

        assertEquals(listOf("我在呢。"), tts.calls)
    }

    @Test
    fun streamingWarmHitsTheSameKeyAsTheFinishedText() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)
        val finished = "我在呢。今天过得怎么样？我下午一直在想你说过的那些话。"

        prefetcher.warmFromStreaming("我在呢。今天")
        advanceUntilIdle()
        prefetcher.take("我在呢。")
        advanceUntilIdle()

        // 定稿后首段仍然是"我在呢。"，预取的那份直接命中，没有再发请求。
        assertEquals(listOf("我在呢。"), tts.calls)
        assertTrue(finished.startsWith("我在呢。"))
    }

    @Test
    fun clearDropsWhateverWasPending() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this)

        prefetcher.warm("被打断的一句。")
        advanceUntilIdle()
        prefetcher.clear()

        // 作废之后再要，只能现合成——但拿到的内容必须是对的。
        val audio = prefetcher.take("被打断的一句。")
        advanceUntilIdle()

        assertEquals("被打断的一句。", audio.getOrThrow().decodeToString())
        assertEquals(2, tts.calls.size)
    }

    @Test
    fun failedPrefetchIsHandedBackInsteadOfThrown() = runTest {
        val tts = FakeTts(failOn = setOf("合成不了的一句。"))
        val prefetcher = SpeechPrefetcher(tts, this)

        prefetcher.warm("合成不了的一句。")
        advanceUntilIdle()
        val audio = prefetcher.take("合成不了的一句。")

        // 预取失败不能变成崩溃：交给调用方决定跳过这一段还是重试。
        assertTrue(audio.isFailure)
        assertEquals("合成失败", audio.exceptionOrNull()?.message)
    }

    @Test
    fun oldestSegmentIsEvictedWhenCapacityIsReached() = runTest {
        val tts = FakeTts()
        val prefetcher = SpeechPrefetcher(tts, this, capacity = 2)

        prefetcher.warm("第一句。")
        advanceUntilIdle()
        prefetcher.warm("第二句。")
        advanceUntilIdle()
        prefetcher.warm("第三句。")
        advanceUntilIdle()

        // 最早那段被挤掉了：再要它会重新合成。
        prefetcher.take("第一句。")
        advanceUntilIdle()

        assertEquals(listOf("第一句。", "第二句。", "第三句。", "第一句。"), tts.calls)
    }

    @Test
    fun cachedSegmentSkipsTheNetworkEntirely() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        cache.store["早就播过的一句。"] = "旧音频".encodeToByteArray()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        val audio = prefetcher.take("早就播过的一句。")
        advanceUntilIdle()

        assertEquals("旧音频", audio.getOrThrow().decodeToString())
        assertTrue(tts.calls.isEmpty(), "缓存命中就不该再发请求")
    }

    @Test
    fun warmedSegmentPrefersCacheOverSynthesis() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        cache.store["播过的一句。"] = "旧音频".encodeToByteArray()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        prefetcher.warm("播过的一句。")
        advanceUntilIdle()
        val audio = prefetcher.take("播过的一句。")
        advanceUntilIdle()

        assertEquals("旧音频", audio.getOrThrow().decodeToString())
        assertTrue(tts.calls.isEmpty())
    }

    @Test
    fun synthesizedSegmentIsWrittenToCache() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        prefetcher.take("第一次播的一句。")
        advanceUntilIdle()

        // 下一次直接命中，不用再请求——这正是这次要解决的问题。
        assertEquals("第一次播的一句。", cache.store["第一次播的一句。"]?.decodeToString())
        assertEquals(1, cache.puts)
    }

    @Test
    fun cacheKeyIgnoresSurroundingWhitespace() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        cache.store["同一句。"] = "旧音频".encodeToByteArray()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        val audio = prefetcher.take("  同一句。 ")
        advanceUntilIdle()

        assertEquals("旧音频", audio.getOrThrow().decodeToString())
        assertTrue(tts.calls.isEmpty())
    }

    @Test
    fun failedSynthesisIsNotCached() = runTest {
        val tts = FakeTts(failOn = setOf("合成不了的一句。"))
        val cache = FakeCache()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        prefetcher.take("合成不了的一句。")
        advanceUntilIdle()

        // 失败存下来就会变成"永久坏记录"，下次还从缓存里读到失败。
        assertEquals(0, cache.puts)
        assertTrue(cache.store.isEmpty())
    }

    @Test
    fun clearKeepsDiskCacheIntact() = runTest {
        val tts = FakeTts()
        val cache = FakeCache()
        val prefetcher = SpeechPrefetcher(tts, this, cache = cache)

        prefetcher.warm("被打断的一句。")
        advanceUntilIdle()
        prefetcher.clear()

        // 内存里待播的作废了，但磁盘那份还在：再播一次不用重新请求。
        val audio = prefetcher.take("被打断的一句。")
        advanceUntilIdle()

        assertEquals("被打断的一句。", audio.getOrThrow().decodeToString())
        assertEquals(1, tts.calls.size)
    }
}
