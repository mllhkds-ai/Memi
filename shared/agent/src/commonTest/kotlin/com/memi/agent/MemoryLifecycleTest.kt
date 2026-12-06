package com.memi.agent

import com.memi.agent.memory.MemoryDecay
import com.memi.agent.memory.MemoryExtractionParser
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 记忆的生命周期：写进去之后还会继续变。
 *
 * 这些用例守的是「不是一次性日志」这件事——重复提到要变牢、改口要覆盖、
 * 没人再提要淡出，而约定/关系这类锚点不能被衰减掉。
 */
class MemoryLifecycleTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun repeatedMentionReinforcesInsteadOfDuplicating() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val writer = MemoryWriter(memories, time)
        val extractor = MemoryCandidateExtractor()

        writer.reconcile(extractor.extract("我喜欢不加糖的美式"), "s1")
        val first = memories.items.single()
        val firstImportance = first.importance

        time.advance(day)
        writer.reconcile(extractor.extract("我喜欢不加糖的美式"), "s1")

        val reinforced = memories.items.single()
        assertEquals(1, memories.items.size, "同一件事不该多出一条")
        assertEquals(2, reinforced.evidenceCount, "第二次提到应当算一次新证据")
        assertTrue(reinforced.importance >= firstImportance, "重复提到应该更牢，而不是原地不动")
        assertEquals(time.nowMillis(), reinforced.lastSeenAt)
    }

    @Test
    fun changedMindRewritesTheSameMemory() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val writer = MemoryWriter(memories, time)
        val extractor = MemoryCandidateExtractor()

        writer.reconcile(extractor.extract("我喜欢不加糖的美式"), "s1")
        time.advance(day)
        writer.reconcile(extractor.extract("我不喜欢不加糖的美式了"), "s1")

        val item = memories.items.single()
        assertTrue(item.content.contains("不喜欢"), "改口以后应该以新说法为准")
    }

    @Test
    fun similarButDifferentFactsAreNotMerged() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val writer = MemoryWriter(memories, time)
        val extractor = MemoryCandidateExtractor()

        writer.reconcile(extractor.extract("我喜欢不加糖的美式"), "s1")
        time.advance(day)
        writer.reconcile(extractor.extract("我喜欢看美剧"), "s1")

        assertEquals(2, memories.items.size, "「美式」和「美剧」是两件事，宁可多一条也不能并掉")
    }

    @Test
    fun sameFactWithMoreDetailStillMerges() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val writer = MemoryWriter(memories, time)
        val extractor = MemoryCandidateExtractor()

        writer.reconcile(extractor.extract("我喜欢不加糖的美式"), "s1")
        time.advance(day)
        writer.reconcile(extractor.extract("我喜欢不加糖的美式咖啡"), "s1")

        assertEquals(1, memories.items.size, "一句包含另一句，算同一件事的细化")
        assertEquals(2, memories.items.single().evidenceCount)
    }

    @Test
    fun idleMemoryFadesButAnchorsSurvive() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val longAgo = time.nowMillis() - 40 * day
        memories.insert(
            MemoryItem(
                id = "m-old",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.PREFERENCE,
                content = "用户喜欢靠窗的位置",
                importance = 0.5f,
                createdAt = longAgo,
                lastAccessedAt = longAgo,
                lastSeenAt = longAgo,
            ),
        )
        memories.insert(
            MemoryItem(
                id = "m-promise",
                layer = MemoryLayer.RELATIONSHIP,
                category = MemoryCategory.PROMISE,
                content = "用户和米米约定周末给妈妈打电话",
                importance = 0.5f,
                createdAt = longAgo,
                lastAccessedAt = longAgo,
                lastSeenAt = longAgo,
            ),
        )
        memories.insert(
            MemoryItem(
                id = "m-faint",
                layer = MemoryLayer.EPISODIC,
                category = MemoryCategory.EVENT,
                content = "用户那天随口提了一句天气",
                importance = 0.28f,
                createdAt = longAgo,
                lastAccessedAt = longAgo,
                lastSeenAt = longAgo,
            ),
        )

        val report = MemoryDecay(memories, time).sweep()

        assertTrue(report.decayed >= 2)
        val fadedOld = memories.items.first { it.id == "m-old" }
        assertTrue(fadedOld.importance < 0.5f, "四十天没再提起，分量应当下沉")
        val promise = memories.items.first { it.id == "m-promise" }
        assertEquals(0.5f, promise.importance, "约定是锚点，不能因为日子久了就变淡")
        val faint = memories.items.first { it.id == "m-faint" }
        assertEquals(MemoryStatus.FADED, faint.status, "又旧又不重要的事该淡出")
    }

    @Test
    fun recentImpressionNeverFadesAway() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val longAgo = time.nowMillis() - 60 * day
        memories.insert(
            MemoryItem(
                id = "digest",
                layer = MemoryLayer.SHORT_TERM,
                category = MemoryCategory.SUMMARY,
                content = "你这阵子在准备面试，嘴上不说，其实很在意。",
                importance = 0.2f,
                createdAt = longAgo,
                lastAccessedAt = longAgo,
                lastSeenAt = longAgo,
            ),
        )

        MemoryDecay(memories, time).sweep()

        val digest = memories.items.single()
        assertEquals(MemoryStatus.ACTIVE, digest.status, "「最近的你」不该被衰减掉")
        assertEquals(0.2f, digest.importance)
    }

    @Test
    fun summaryNeverCompetesForRecall() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val now = time.nowMillis()
        memories.insert(
            MemoryItem(
                id = "digest",
                layer = MemoryLayer.SHORT_TERM,
                category = MemoryCategory.SUMMARY,
                content = "这段时间你提到工作有点累，也在准备搬家。",
                importance = 0.95f,
                createdAt = now,
                lastAccessedAt = now,
            ),
        )
        memories.insert(
            MemoryItem(
                id = "fact",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.FACT,
                content = "用户住在杭州",
                importance = 0.6f,
                createdAt = now,
                lastAccessedAt = now,
            ),
        )

        val gateway = MemoryGateway(memories, time)
        val perception = RuleBasedPerceptionEngine().analyze("今天吃什么好呢", emptyList())
        val recalled = gateway.recall("今天吃什么好呢", perception)

        assertTrue(recalled.none { it.id == "digest" }, "摘要不参与召回，它和工作记忆里的原文重复")
        assertTrue(recalled.none { it.id == "fact" }, "无关的事不该因为分量高就被硬塞进来")
    }

    @Test
    fun anchorMemoryStillSurfacesWithoutKeywordOverlap() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val now = time.nowMillis()
        memories.insert(
            MemoryItem(
                id = "anchor",
                layer = MemoryLayer.RELATIONSHIP,
                category = MemoryCategory.PROMISE,
                content = "用户和米米约定周末给妈妈打电话",
                importance = 0.9f,
                createdAt = now,
                lastAccessedAt = now,
            ),
        )
        val gateway = MemoryGateway(memories, time)
        val perception = RuleBasedPerceptionEngine().analyze("在干嘛", emptyList())
        val recalled = gateway.recall("在干嘛", perception)
        assertTrue(recalled.any { it.id == "anchor" }, "重要的约定应当一直被记得")
    }

    @Test
    fun structuredExtractionCarriesImportanceAndNickname() {
        val raw = """
            ```json
            {"digest":"你这周都在赶项目，睡得晚，但说起它的时候是有点骄傲的。",
             "importance":0.7,"valence":0.2,
             "memories":[
               {"text":"用户在做一款记账 App","kind":"fact","importance":0.75,"valence":0.1},
               {"text":"用户讨厌被催进度","kind":"preference","importance":0.65},
               {"text":"用户下周三要面试","kind":"event","importance":0.8,"valence":-0.2}
             ],
             "nickname":"小满"}
            ```
        """.trimIndent()

        val extraction = assertNotNull(MemoryExtractionParser.parse(raw))
        assertEquals(3, extraction.memories.size)
        assertEquals(0.75f, extraction.memories.first().importance, 0.001f)
        assertEquals(MemoryLayer.EPISODIC, extraction.memories.last().layer)
        assertEquals(MemoryCategory.EVENT, extraction.memories.last().category)
        assertEquals("小满", extraction.nickname)
        assertEquals(0.7f, extraction.digestImportance, 0.001f)
    }

    @Test
    fun brokenExtractionFallsBackInsteadOfThrowing() {
        assertNull(MemoryExtractionParser.parse("这轮没什么特别的"))
        assertNull(MemoryExtractionParser.parse("{"))
    }

    @Test
    fun nicknameIsNotAcceptedWhenTooGeneric() {
        val parsed = MemoryExtractionParser.parse(
            """{"memories":[],"nickname":"助手"}""",
        )
        assertNull(parsed?.nickname)
    }
}
