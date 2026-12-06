package com.memi.domain.model

import kotlinx.serialization.Serializable

/** 意图来源：显式说出 / 未明说但表现出的偏好 / 特定场景下的惯例。 */
@Serializable
enum class IntentionKind {
    EXPLICIT,
    PREFERENCE,
    ROUTINE,
}

@Serializable
enum class IntentionStatus {
    ACTIVE,
    STALE,
    CONTRADICTED,
    ARCHIVED,
}

/**
 * 从多次交互中沉淀下来的「关于用户」的长期画像。
 * 与 MemoryItem 分开存储：记忆是一次性的事，意图是跨场景的规律。
 */
@Serializable
data class IntentionProfile(
    val id: String,
    val kind: IntentionKind,
    val subject: String,
    val statement: String,
    val contexts: List<String> = emptyList(),
    val confidence: Float = 0.5f,
    val evidenceCount: Int = 1,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val lastVerifiedAt: Long = lastSeenAt,
    val status: IntentionStatus = IntentionStatus.ACTIVE,
    val sourceSessionId: String? = null,
    val supersededBy: String? = null,
) {
    /** 超过有效期未复核的偏好视为过期，召回时降权而不是删除。 */
    fun isExpired(now: Long, windowMillis: Long): Boolean =
        status == IntentionStatus.ACTIVE && now - lastVerifiedAt > windowMillis

    /** 是否可作为「当前有效」的画像注入上下文。 */
    fun isUsable(now: Long, windowMillis: Long): Boolean =
        status == IntentionStatus.ACTIVE && !isExpired(now, windowMillis)
}

/** LLM 或规则抽取出的、尚未落库的意图候选。 */
data class IntentionCandidate(
    val kind: IntentionKind,
    val subject: String,
    val statement: String,
    val contexts: List<String> = emptyList(),
    val confidence: Float = 0.5f,
    val contradictsSubject: String? = null,
)

/** 抽取结果：新增与冲突分开，冲突需要温和求证而不是直接覆盖。 */
data class IntentionExtraction(
    val candidates: List<IntentionCandidate> = emptyList(),
    val contradictions: List<IntentionCandidate> = emptyList(),
)
