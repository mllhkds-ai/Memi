package com.memi.agent.memory

import com.memi.domain.model.Ids
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.text.TextSignals

/**
 * 把抽取出来的小事**并进**已有的认知，而不是一条条追加。
 *
 * 以前的写法是「相似就跳过」：同一句话说十遍，库里只有一条，而且它还停在第一次的
 * 分量上。这等于她永远只记得「你提过一次」，而不是「这件事翻来覆去出现过」。
 * 现在改成强化：证据 +1、分量往上抬一点、最近一次听到的时间往前推。
 *
 * 三种情况分开处理：
 * - 没见过的：新建；
 * - 同一件事又说了一次：强化（[reinforce]）；
 * - 说法变了（喜欢 → 不喜欢）：就地改写，并让出负向情绪，供人格与语气参考。
 */
class MemoryWriter(
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
) {

    data class ReconcileResult(
        val created: Int = 0,
        val reinforced: Int = 0,
        val rewritten: Int = 0,
    ) {
        val total: Int get() = created + reinforced + rewritten
    }

    /** 兼容旧调用点：只要个数的场景仍然可以用。 */
    suspend fun saveExtracted(candidates: List<ExtractedMemory>, sessionId: String?): Int =
        reconcile(candidates, sessionId).total

    suspend fun reconcile(candidates: List<ExtractedMemory>, sessionId: String?): ReconcileResult {
        if (candidates.isEmpty()) return ReconcileResult()
        val now = time.nowMillis()
        val existing = memoryRepository.candidates(now, DEDUP_WINDOW).toMutableList()
        // 同一批里可能有两条指向同一条旧记忆，改完要立刻写回快照，否则后者会覆盖前者。
        val touched = mutableMapOf<String, MemoryItem>()
        var created = 0
        var reinforced = 0
        var rewritten = 0

        for (candidate in candidates) {
            val pool = if (touched.isEmpty()) existing else existing.map { touched[it.id] ?: it }
            val scored = pool
                .asSequence()
                .filter { it.category == candidate.category || it.layer == candidate.layer }
                .map { it to TextSignals.similarity(it.content, candidate.content) }
                .toList()

            // 先认「改了口」：相似度不低，但一边带否定一边不带。
            // 这一步必须比合并宽松——否则旧的「喜欢」留着、新的「不喜欢」另起一条，两条会一起进 Prompt。
            val contradiction = scored
                .filter { it.second >= CONTRADICTION_SIM && polarity(it.first.content) != polarity(candidate.content) }
                .maxByOrNull { it.second }
                ?.first

            // 再认「同一句话又说了一次」。
            // 合并要保守：宁可多一条重复，也不能把「喜欢美式」和「喜欢美剧」并成一条。
            val match = contradiction
                ?: scored
                    .filter { shouldMerge(it.first.content, candidate.content, it.second) }
                    .maxByOrNull { it.second }
                    ?.first

            if (match == null) {
                memoryRepository.insert(
                    MemoryItem(
                        id = Ids.newId("mem"),
                        layer = candidate.layer,
                        category = candidate.category,
                        content = candidate.content,
                        keywords = candidate.keywords.toList(),
                        importance = candidate.importance,
                        emotionalValence = candidate.emotionalValence,
                        createdAt = now,
                        lastAccessedAt = now,
                        ttlAt = if (candidate.layer == MemoryLayer.EPISODIC) now + EPISODIC_TTL else null,
                        sessionId = sessionId,
                        evidenceCount = 1,
                        lastSeenAt = now,
                    ),
                )
                created++
                continue
            }

            val similarity = TextSignals.similarity(match.content, candidate.content)
            val next = reinforce(match, candidate, similarity, now)
            memoryRepository.update(next)
            touched[match.id] = next
            if (next.content != match.content) rewritten++ else reinforced++
        }
        return ReconcileResult(created = created, reinforced = reinforced, rewritten = rewritten)
    }

    private fun reinforce(
        previous: MemoryItem,
        candidate: ExtractedMemory,
        similarity: Float,
        now: Long,
    ): MemoryItem {
        val evidence = (previous.evidenceCount + 1).coerceAtMost(MAX_EVIDENCE)
        // 重复提到会「更牢」，但不是无限逼近 1：分量越高，单次加成越小，
        // 这样新认识的一件小事可能很快变重要，陈年旧账也不会被几句寒暄顶满。
        val headroom = (1f - previous.importance).coerceAtLeast(0f)
        val evidenceBoost = EVIDENCE_BOOST * headroom
        val target = maxOf(previous.importance, candidate.importance)
        val importance = (previous.importance + (target - previous.importance) * 0.5f + evidenceBoost)
            .coerceIn(0.05f, 0.98f)

        // 说法变了就以新的为准：重复度高、但一边带否定一边不带，属于「改了口」。
        val shifted = similarity >= 0.5f && polarity(previous.content) != polarity(candidate.content)
        val content = when {
            shifted -> candidate.content
            candidate.content.length > previous.content.length * 1.3f -> candidate.content
            else -> previous.content
        }

        return previous.copy(
            content = content,
            keywords = (previous.keywords + candidate.keywords).distinct().take(MAX_KEYWORDS),
            importance = importance,
            emotionalValence = if (candidate.emotionalValence == 0f) {
                previous.emotionalValence
            } else {
                candidate.emotionalValence
            },
            evidenceCount = evidence,
            lastSeenAt = now,
            status = MemoryStatus.ACTIVE,
            ttlAt = if (previous.layer == MemoryLayer.EPISODIC) now + EPISODIC_TTL else previous.ttlAt,
        )
    }

    /**
     * 两条记忆算不算「同一件事」。
     *
     * 字符 bigram 的 Jaccard 对「美式 / 美剧」这种一字之差过于敏感（能到 0.8），
     * 所以除了相似度还要求「一句包含另一句」，或者相似到几乎逐字一致。
     * 合并错了会丢掉一条真实记忆，合并少了最多是多一条重复——两种代价不对称，所以往保守那边站。
     */
    private fun shouldMerge(existing: String, candidate: String, similarity: Float): Boolean {
        if (existing == candidate) return true
        if (similarity >= NEAR_IDENTICAL_THRESHOLD) return true
        if (similarity < MERGE_THRESHOLD) return false
        val a = TextSignals.normalize(existing)
        val b = TextSignals.normalize(candidate)
        return a.contains(b) || b.contains(a)
    }

    /** 粗略的正负极性，只用来判断「是不是改了口」，不参与任何打分。 */
    private fun polarity(text: String): Int = when {
        NEGATIVE_MARKERS.any { it in text } -> -1
        else -> 1
    }

    private companion object {
        const val DEDUP_WINDOW = 200
        /** 相似到这个程度、且一句包含另一句，才算重复。 */
        const val MERGE_THRESHOLD = 0.78f
        /** 近乎逐字一致时，不再要求包含关系。 */
        const val NEAR_IDENTICAL_THRESHOLD = 0.90f
        /** 「改了口」的相似度下限：再低就不是同一件事了。 */
        const val CONTRADICTION_SIM = 0.60f
        const val EPISODIC_TTL = 30L * 24 * 60 * 60 * 1000
        const val MAX_EVIDENCE = 99
        const val MAX_KEYWORDS = 16
        const val EVIDENCE_BOOST = 0.02f

        val NEGATIVE_MARKERS = listOf("不喜欢", "讨厌", "不再", "戒了", "不想", "受不了")
    }
}
