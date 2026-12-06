package com.memi.domain.audit

import kotlinx.serialization.Serializable

@Serializable
enum class AgentAuditType {
    SKILL_ACTIVATED,
    TOOL_EXECUTED,
    ACTION_REQUESTED,
    ACTION_CONFIRMED,
    ACTION_CANCELLED,

    /** 回执卡的状态变化（确认/重试/取消/过期/响铃）。 */
    CARD_STATE,

    /** 系统能力变更（Shizuku 一键开启/手动开启的结果）。 */
    CAPABILITY_CHANGED,
}

/**
 * 技能/工具审计条目。只记录治理所需信息：
 * 技能 ID、工具 ID、结果与原因，不保存用户原文或日程内容。
 */
@Serializable
data class AgentAuditEntry(
    val id: String,
    val type: AgentAuditType,
    val skillId: String? = null,
    val skillName: String? = null,
    val toolId: String? = null,
    val detail: String? = null,
    val success: Boolean = true,
    val createdAt: Long,
    val sessionId: String? = null,
)
