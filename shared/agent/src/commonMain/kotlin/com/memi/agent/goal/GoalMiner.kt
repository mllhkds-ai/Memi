package com.memi.agent.goal

import com.memi.domain.model.Goal
import com.memi.domain.model.GoalCandidate
import com.memi.domain.model.Ids
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.GoalRepository

data class GoalMiningOutcome(
    val created: Int = 0,
    val skippedDuplicate: Int = 0,
)

/**
 * 从对话里提炼目标/承诺，落进可跟进的账本。
 * - 时间表达交给 GoalDueParser，解析不出就记录但不设截止（不触发提醒）；
 * - 与未完成目标标题相似的视为同一件事，不重复创建；
 * - 无 LLM 配置时不做抽取（避免规则误记），保持克制。
 */
class GoalMiner(
    private val languageModel: LanguageModel,
    private val goalRepository: GoalRepository,
    private val dueParser: GoalDueParser,
    private val time: TimeProvider,
) {
    suspend fun mine(transcript: String, sessionId: String?): GoalMiningOutcome {
        if (transcript.isBlank() || !languageModel.isConfigured) return GoalMiningOutcome()
        val openTitles = goalRepository.open().map { it.title }
        val candidates = runCatching {
            languageModel.complete(
                GoalExtractionPrompt.build(transcript, openTitles),
                temperature = 0.2f,
            )
        }.getOrNull()?.let { GoalExtractionParser.parse(it) } ?: return GoalMiningOutcome()

        var created = 0
        var skipped = 0
        for (candidate in candidates) {
            if (goalRepository.findOpenByTitle(candidate.title) != null) {
                skipped++
                continue
            }
            val now = time.nowMillis()
            goalRepository.insert(candidate.toGoal(now, sessionId))
            created++
        }
        return GoalMiningOutcome(created, skipped)
    }

    private fun GoalCandidate.toGoal(now: Long, sessionId: String?): Goal = Goal(
        id = Ids.newId("goal"),
        title = title,
        source = source,
        status = com.memi.domain.model.GoalStatus.OPEN,
        createdAt = now,
        dueAt = dueParser.parse(dueHint),
        note = note,
        sessionId = sessionId,
        originalText = null,
    )
}
