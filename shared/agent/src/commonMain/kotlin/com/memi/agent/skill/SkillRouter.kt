package com.memi.agent.skill

import com.memi.domain.model.ContextBudget
import com.memi.domain.model.EmbeddingModel
import com.memi.domain.skill.SkillManifest
import kotlin.math.sqrt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SkillSelection(
    val manifest: SkillManifest,
    val score: Float,
    val reason: String,
)

/**
 * 技能路由：规则命中优先，规则没命中时用本地向量召回兜底。
 * 技能目录不进 Prompt，只有 Top 1~2 会进入上下文。
 */
class SkillRouter(
    private val embeddingModel: EmbeddingModel,
    private val skills: List<SkillManifest> = BuiltInSkills.all,
) {
    private val vectors = mutableMapOf<String, FloatArray>()
    private val vectorMutex = Mutex()

    suspend fun route(
        text: String,
        enabledSkillIds: Set<String>? = null,
        limit: Int = ContextBudget.MAX_ACTIVE_SKILLS,
    ): List<SkillSelection> {
        if (text.isBlank()) return emptyList()
        val normalized = text.lowercase()
        val inputVector = runCatching { embeddingModel.embed(text) }.getOrNull()

        val selections = mutableListOf<SkillSelection>()
        skills.filter { enabledSkillIds?.contains(it.id) ?: it.enabledByDefault }.forEach { skill ->
            val keywordHit = skill.triggers.any { trigger -> trigger.lowercase() in normalized }
            val similarity = if (inputVector == null) 0f else cosine(inputVector, vectorFor(skill))
            if (keywordHit || similarity >= SIMILARITY_THRESHOLD) {
                selections += SkillSelection(
                    manifest = skill,
                    score = if (keywordHit) 1f else similarity,
                    reason = if (keywordHit) "keyword" else "embedding",
                )
            }
        }

        return selections
            .sortedByDescending { it.score }
            .take(limit)
    }

    private suspend fun vectorFor(skill: SkillManifest): FloatArray = vectorMutex.withLock {
        vectors[skill.id]?.let { return@withLock it }
        val text = "${skill.name} ${skill.description} ${skill.triggers.joinToString(" ")}"
        val vector = runCatching { embeddingModel.embed(text) }.getOrNull() ?: FloatArray(0)
        vectors[skill.id] = vector
        vector
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (index in a.indices) {
            dot += a[index] * b[index]
            normA += a[index] * a[index]
            normB += b[index] * b[index]
        }
        if (normA == 0f || normB == 0f) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0f, 1f)
    }

    private companion object {
        const val SIMILARITY_THRESHOLD = 0.30f
    }
}
