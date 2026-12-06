package com.memi.agent.intention

import com.memi.domain.model.Ids
import com.memi.domain.model.IntentionCandidate
import com.memi.domain.model.IntentionExtraction
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.text.TextSignals

/** 一次挖掘的产出，供巩固流程记录与 UI 轻量提示。 */
data class IntentionMiningOutcome(
    val created: Int = 0,
    val reinforced: Int = 0,
    val contradicted: Int = 0,
    val staleMarked: Int = 0,
)

/**
 * 意图挖掘：从一段对话里提炼偏好/惯例，合并进画像。
 *
 * 关键规则（对应「刻舟求剑」难题）：
 * - 新证据强化旧画像时提升置信度并刷新复核时间；
 * - 冲突证据不直接覆盖，而是把旧画像标为 CONTRADICTED、新画像标为待求证；
 * - 长期未复核的画像降为 STALE，召回时过滤，但不删除。
 */
class IntentionMiner(
    private val languageModel: LanguageModel,
    private val intentionRepository: IntentionRepository,
    private val time: TimeProvider,
    private val staleWindowMillis: Long = DEFAULT_STALE_WINDOW,
) {
    suspend fun mine(transcript: String, sessionId: String?): IntentionMiningOutcome {
        if (transcript.isBlank()) return IntentionMiningOutcome()

        val existing = intentionRepository.all()
        val extraction = if (languageModel.isConfigured) {
            runCatching {
                languageModel.complete(
                    IntentionExtractionPrompt.build(transcript, existing.map { it.subject }),
                    temperature = 0.2f,
                )
            }.getOrNull()?.let { IntentionExtractionParser.parse(it) } ?: IntentionExtraction()
        } else {
            IntentionExtraction()
        }
        if (extraction.candidates.isEmpty() && extraction.contradictions.isEmpty()) {
            return IntentionMiningOutcome(staleMarked = markStale(existing))
        }

        var created = 0
        var reinforced = 0
        var contradicted = 0

        for (candidate in extraction.candidates) {
            val match = findMatch(candidate.subject, existing)
            if (match != null) {
                reinforce(match, candidate)
                reinforced++
            } else {
                intentionRepository.upsert(newProfile(candidate, sessionId))
                created++
            }
        }

        for (candidate in extraction.contradictions) {
            val target = findMatch(candidate.contradictsSubject ?: candidate.subject, existing)
            if (target != null) {
                intentionRepository.updateStatus(target.id, IntentionStatus.CONTRADICTED)
                intentionRepository.upsert(
                    newProfile(candidate, sessionId).copy(
                        confidence = candidate.confidence.coerceAtMost(0.5f),
                        supersededBy = target.id,
                    ),
                )
                contradicted++
            } else {
                intentionRepository.upsert(newProfile(candidate, sessionId))
                created++
            }
        }

        return IntentionMiningOutcome(
            created = created,
            reinforced = reinforced,
            contradicted = contradicted,
            staleMarked = markStale(intentionRepository.all()),
        )
    }

    /** 召回时取当前有效的画像，按情境标签与查询词的重合度排序。 */
    suspend fun usableFor(query: String, keywords: Set<String>): List<IntentionProfile> {
        val now = time.nowMillis()
        val queryTokens = TextSignals.bigrams(query).toSet() + keywords
        return intentionRepository.all()
            .filter { it.isUsable(now, staleWindowMillis) }
            .sortedByDescending { profile ->
                val contextHits = profile.contexts.count { ctx -> queryTokens.any { it.contains(ctx) || ctx.contains(it) } }
                profile.confidence + contextHits * 0.15f
            }
            .take(MAX_INJECT)
    }

    private fun newProfile(candidate: IntentionCandidate, sessionId: String?): IntentionProfile {
        val now = time.nowMillis()
        return IntentionProfile(
            id = Ids.newId("int"),
            kind = candidate.kind,
            subject = candidate.subject,
            statement = candidate.statement,
            contexts = candidate.contexts,
            confidence = candidate.confidence,
            evidenceCount = 1,
            firstSeenAt = now,
            lastSeenAt = now,
            lastVerifiedAt = now,
            status = IntentionStatus.ACTIVE,
            sourceSessionId = sessionId,
        )
    }

    private suspend fun reinforce(profile: IntentionProfile, candidate: IntentionCandidate) {
        val now = time.nowMillis()
        val confidenceGain = if (candidate.kind == IntentionKind.ROUTINE) 0.12f else 0.09f
        intentionRepository.upsert(
            profile.copy(
                confidence = (profile.confidence + confidenceGain).coerceAtMost(0.95f),
                evidenceCount = profile.evidenceCount + 1,
                lastSeenAt = now,
                lastVerifiedAt = now,
                status = IntentionStatus.ACTIVE,
                contexts = (profile.contexts + candidate.contexts).distinct().take(3),
            ),
        )
    }

    private fun findMatch(subject: String, profiles: List<IntentionProfile>): IntentionProfile? {
        val normalized = TextSignals.normalize(subject)
        return profiles.firstOrNull { profile ->
            profile.status == IntentionStatus.ACTIVE &&
                (profile.subject == subject || TextSignals.similarity(
                    TextSignals.normalize(profile.subject),
                    normalized,
                ) >= MATCH_THRESHOLD)
        }
    }

    private suspend fun markStale(profiles: List<IntentionProfile>): Int {
        val now = time.nowMillis()
        var count = 0
        profiles.forEach { profile ->
            if (profile.isExpired(now, staleWindowMillis)) {
                intentionRepository.updateStatus(profile.id, IntentionStatus.STALE)
                count++
            }
        }
        return count
    }

    private companion object {
        const val DEFAULT_STALE_WINDOW = 30L * 24 * 60 * 60 * 1000
        const val MATCH_THRESHOLD = 0.72f
        const val MAX_INJECT = 5
    }
}
