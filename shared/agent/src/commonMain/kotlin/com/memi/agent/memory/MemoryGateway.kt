package com.memi.agent.memory

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.PerceptionResult
import com.memi.domain.model.ContextBudget
import com.memi.domain.model.EmbeddingModel
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryDigest
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.VectorIndexState
import com.memi.domain.repository.VectorMatch
import com.memi.domain.text.TextSignals
import kotlin.math.max
import kotlin.math.min

/**
 * 召回流水线：候选 → 融合重排 → 相似去重 → 预算裁剪 → 卡片化。
 *
 * 两条硬规矩：
 * 1. 摘要不参与召回。它说的是「这一段聊了什么」，和工作记忆里的原文高度重复，
 *    而且不挑话题，一旦混进来就会霸占卡片预算——以前每条摘要还都是 0.55 的重要度，
 *    等于每轮都往上下文塞一段和当前话题无关的旧总结。
 * 2. 先看相关性再看分量。分量高只说明「这件事重要」，不说明「现在该想起来」。
 *    所以不相关的候选，分量再高也进不来；真的属于锚点（>=0.85）的少数几条例外。
 */
class MemoryGateway(
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
    private val embeddingModel: EmbeddingModel? = null,
    private val vectorIndex: MemoryVectorIndex? = null,
) {
    suspend fun recall(query: String, perception: PerceptionResult): List<MemoryDigest> {
        val now = time.nowMillis()
        val vectorHits = vectorHits(query)
        val lexicalCandidates = memoryRepository.candidates(now, CANDIDATE_LIMIT)
        val vectorCandidates = if (vectorHits.isEmpty()) {
            emptyList()
        } else {
            memoryRepository.byIds(vectorHits.map { it.memoryId }.toSet())
                .filter { it.status == com.memi.domain.model.MemoryStatus.ACTIVE }
                .filter { it.category != MemoryCategory.SUMMARY }
                .filter { it.ttlAt?.let { ttl -> ttl > now } ?: true }
        }
        val candidates = (lexicalCandidates + vectorCandidates)
            .filter { it.category != MemoryCategory.SUMMARY }
            .distinctBy { it.id }
        if (candidates.isEmpty()) return emptyList()

        val similarityById = vectorHits.associate { hit ->
            hit.memoryId to (1f - hit.distance).coerceIn(0f, 1f)
        }
        val hybridEnabled = vectorHits.isNotEmpty()
        val scored = candidates
            .map { item ->
                val relevance = relevanceOf(query, item)
                val keywordHits = keywordHitRate(item, perception)
                val semantic = similarityById[item.id] ?: 0f
                ScoredMemory(
                    item = item,
                    relevance = relevance,
                    keywordHits = keywordHits,
                    semantic = semantic,
                    score = score(
                        item = item,
                        relevance = relevance,
                        keywordHits = keywordHits,
                        perception = perception,
                        now = now,
                        semanticSimilarity = semantic,
                        hybrid = hybridEnabled,
                    ),
                )
            }
            // 相关性闸门：宁可这一轮什么也想不起来，也不要硬塞一段不相干的小事。
            // 向量命中要单独放行——「推荐点喝的」和「喜欢不加糖的美式」字面上一个词都不重，
            // 只有语义能把它们连起来，这正是向量召回存在的意义。
            .filter {
                it.relevance >= MIN_RELEVANCE ||
                    it.keywordHits > 0f ||
                    it.semantic >= MIN_SEMANTIC ||
                    it.item.importance >= ANCHOR_IMPORTANCE
            }
            .filter { it.score >= MIN_SCORE }
            .sortedByDescending { it.score }

        val selected = mutableListOf<MemoryDigest>()
        val selectedRaw = mutableListOf<MemoryItem>()
        var usedTokens = 0

        for (candidate in scored) {
            if (selected.size >= ContextBudget.MAX_MEMORY_CARDS) break
            val duplicated = selectedRaw.any {
                TextSignals.similarity(it.content, candidate.item.content) >= 0.82f
            }
            if (duplicated) continue

            val content = TextSignals.compact(candidate.item.content, ContextBudget.MAX_MEMORY_CARD_CHARS)
            val estimated = content.length + 8
            if (usedTokens + estimated > ContextBudget.MEMORY_TOKEN_BUDGET && selected.isNotEmpty()) break
            usedTokens += estimated
            selectedRaw += candidate.item
            selected += MemoryDigest(
                id = candidate.item.id,
                layer = candidate.item.layer,
                content = content,
                importance = candidate.item.importance,
                score = candidate.score,
            )
        }

        if (selected.isNotEmpty()) {
            memoryRepository.touch(selected.map { it.id }, now)
        }
        return selected
    }

    /**
     * 这个会话「最近的你」。
     *
     * 它不进召回池（摘要和工作记忆里的原文高度重复），而是作为固定的一段背景
     * 每轮注入：用户隔几天回来，她仍然接得上前面的日子，这比多塞两张记忆卡片有用。
     */
    suspend fun digest(sessionId: String): String? = runCatching {
        memoryRepository.digestForSession(sessionId)?.content
    }.getOrNull()

    /** 关键词命中率；用感知层抽出来的词，正好是「这一轮在聊什么」。 */
    private fun keywordHitRate(item: MemoryItem, perception: PerceptionResult): Float {
        if (item.keywords.isEmpty()) return 0f
        val hits = item.keywords.count { it in perception.keywords }
        return hits.toFloat() / item.keywords.size
    }

    /**
     * 相关性取「整句相似」和「关键词覆盖」里更高的那个。
     * 只用整句 Jaccard 时，一句长记忆和一句短提问会被长度差压得很低；
     * 只用关键词又会把「今天」「有点」这种噪音当成命中。
     */
    private fun relevanceOf(query: String, item: MemoryItem): Float {
        val lexical = TextSignals.similarity(query, item.content)
        val queryBigrams = TextSignals.bigrams(query)
        val overlap = if (queryBigrams.isEmpty() || item.keywords.isEmpty()) {
            0f
        } else {
            queryBigrams.count { bigram -> bigram in item.keywords }.toFloat() / queryBigrams.size
        }
        return max(lexical, overlap * 0.75f)
    }

    private fun score(
        item: MemoryItem,
        relevance: Float,
        keywordHits: Float,
        perception: PerceptionResult,
        now: Long,
        semanticSimilarity: Float,
        hybrid: Boolean,
    ): Float {
        val recency = recencyScore(item.createdAt, now)
        val emotionMatch = when {
            item.emotionalValence > 0.2f && perception.emotion == Emotion.JOY -> 1f
            item.emotionalValence < -0.2f &&
                perception.emotion in listOf(Emotion.SADNESS, Emotion.ANXIETY, Emotion.ANGER) -> 1f
            else -> 0f
        }
        val anchorBoost = if (item.importance >= ANCHOR_IMPORTANCE) 0.08f else 0f
        val accessBoost = min(item.accessCount * 0.01f, 0.06f)
        // 同一件事被提过很多次，说明它在她心里更牢——这正是「证据」该起的作用。
        val evidenceBoost = min((item.evidenceCount - 1) * 0.012f, 0.08f)

        return if (hybrid) {
            semanticSimilarity * 0.34f +
                relevance * 0.22f +
                keywordHits * 0.06f +
                item.importance * 0.20f +
                recency * 0.06f +
                emotionMatch * 0.04f +
                anchorBoost +
                accessBoost +
                evidenceBoost
        } else {
            relevance * 0.46f +
                keywordHits * 0.10f +
                item.importance * 0.26f +
                recency * 0.08f +
                emotionMatch * 0.04f +
                anchorBoost +
                accessBoost +
                evidenceBoost
        }
    }

    private suspend fun vectorHits(query: String): List<VectorMatch> {
        val model = embeddingModel ?: return emptyList()
        val index = vectorIndex ?: return emptyList()
        if (index.status.value.state == VectorIndexState.UNAVAILABLE) return emptyList()
        val vector = runCatching { model.embed(query) }.getOrNull() ?: return emptyList()
        return runCatching { index.search(vector, VECTOR_TOP_K) }.getOrDefault(emptyList())
    }

    private fun recencyScore(createdAt: Long, now: Long): Float {
        val days = max(0f, (now - createdAt).toFloat() / DAY_MILLIS)
        return 1f / (1f + days / 30f)
    }

    private data class ScoredMemory(
        val item: MemoryItem,
        val relevance: Float,
        val keywordHits: Float,
        val semantic: Float,
        val score: Float,
    )

    private companion object {
        const val CANDIDATE_LIMIT = 120
        const val VECTOR_TOP_K = 30
        const val MIN_SCORE = 0.24f

        /** 相关性的底线：低于这个就当作「不相干」。 */
        const val MIN_RELEVANCE = 0.05f

        /** 语义相似度到这就算命中，哪怕字面完全不重。 */
        const val MIN_SEMANTIC = 0.30f

        /** 到这个分量才允许跳过相关性检查（锚点强制）。 */
        const val ANCHOR_IMPORTANCE = 0.88f

        const val DAY_MILLIS = 86_400_000f
    }
}
