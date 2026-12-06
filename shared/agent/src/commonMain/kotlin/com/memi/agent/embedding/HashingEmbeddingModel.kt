package com.memi.agent.embedding

import com.memi.domain.model.EmbeddingModel
import com.memi.domain.text.TextSignals
import kotlin.math.sqrt

/**
 * P1 的端侧基线 embedding：字符 unigram + bigram + 全文 的带符号哈希向量。
 * 完全离线、确定性、零模型体积，先把 sqlite-vec 与混合召回管线跑通；
 * 后续用真正的端侧语义模型替换时，维度/模型变化会触发索引重建。
 */
class HashingEmbeddingModel(
    override val dimension: Int = DEFAULT_DIMENSION,
) : EmbeddingModel {

    override val name: String = "local-hash-$dimension"

    override suspend fun embed(text: String): FloatArray = embedText(text)

    fun embedText(text: String): FloatArray {
        val normalized = TextSignals.normalize(text)
        val vector = FloatArray(dimension)
        if (normalized.isEmpty()) return vector

        fun add(token: String, weight: Float) {
            val hash = fnv1a(token)
            val index = (hash and Int.MAX_VALUE) % dimension
            val sign = if (hash and 1 == 1) -1f else 1f
            vector[index] += sign * weight
        }

        normalized.forEach { ch -> add("u:$ch", UNIGRAM_WEIGHT) }
        for (index in 0 until normalized.length - 1) {
            add("b:${normalized[index]}${normalized[index + 1]}", BIGRAM_WEIGHT)
        }
        add("t:$normalized", TEXT_WEIGHT)

        var norm = 0f
        vector.forEach { norm += it * it }
        if (norm > 0f) {
            val length = sqrt(norm)
            vector.forEachIndexed { index, value -> vector[index] = value / length }
        }
        return vector
    }

    private fun fnv1a(value: String): Int {
        var hash = -0x7ee3623b // 2166136261
        value.forEach { ch ->
            hash = hash xor ch.code
            hash *= 16777619
        }
        return hash
    }

    companion object {
        const val DEFAULT_DIMENSION = 384
        private const val UNIGRAM_WEIGHT = 0.35f
        private const val BIGRAM_WEIGHT = 1f
        private const val TEXT_WEIGHT = 0.25f
    }
}
