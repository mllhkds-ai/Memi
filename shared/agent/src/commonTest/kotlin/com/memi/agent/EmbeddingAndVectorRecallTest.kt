package com.memi.agent

import com.memi.agent.embedding.HashingEmbeddingModel
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.repository.VectorMatch
import kotlinx.coroutines.test.runTest
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmbeddingAndVectorRecallTest {

    private val model = HashingEmbeddingModel()

    @Test
    fun identicalTextHasCosineOne() {
        val vector = model.embedText("我喜欢不加糖的美式")
        assertEquals(1f, cosine(vector, vector), 0.0001f)
        assertEquals(384, vector.size)
    }

    @Test
    fun relatedTextIsCloserThanUnrelatedText() {
        val query = model.embedText("今天想喝杯美式")
        val related = model.embedText("用户喜欢不加糖的美式")
        val unrelated = model.embedText("明天要去看牙医")
        assertTrue(cosine(query, related) > cosine(query, unrelated))
    }

    @Test
    fun vectorHitSurfacesMemoryWithoutLexicalOverlap() = runTest {
        val time = FakeTime()
        val memories = FakeMemoryRepository()
        val index = FakeVectorIndex()
        val now = time.nowMillis()
        memories.insert(
            MemoryItem(
                id = "m1",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.PREFERENCE,
                content = "用户喜欢不加糖的美式",
                importance = 0.4f,
                createdAt = now,
                lastAccessedAt = now,
            ),
        )
        memories.insert(
            MemoryItem(
                id = "m2",
                layer = MemoryLayer.SEMANTIC,
                category = MemoryCategory.FACT,
                content = "用户住在杭州",
                importance = 0.4f,
                createdAt = now,
                lastAccessedAt = now,
            ),
        )
        index.matches = listOf(VectorMatch(memoryId = "m1", distance = 0.05f))

        val gateway = MemoryGateway(memories, time, model, index)
        val perception = RuleBasedPerceptionEngine().analyze("推荐点喝的", emptyList())
        val recalled = gateway.recall("推荐点喝的", perception)

        assertEquals("m1", recalled.firstOrNull()?.id)
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (index in a.indices) {
            dot += a[index] * b[index]
            normA += a[index] * a[index]
            normB += b[index] * b[index]
        }
        if (normA == 0f || normB == 0f) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(-1f, 1f)
    }
}
