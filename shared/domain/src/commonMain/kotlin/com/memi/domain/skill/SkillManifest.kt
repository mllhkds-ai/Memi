package com.memi.domain.skill

enum class SkillCategory { DAILY, CALENDAR, MEMORY, HEALTH, DEVICE, CONTENT }

enum class SkillRisk { LOW, MEDIUM, HIGH }

/**
 * 技能不是工具：它是一套玩法/工作流，可以引用零个或多个工具。
 * 只把命中的技能说明注入 Prompt，避免技能数量增长导致上下文爆炸。
 */
data class SkillManifest(
    val id: String,
    val name: String,
    val description: String,
    val triggers: List<String>,
    val category: SkillCategory,
    val risk: SkillRisk,
    val toolIds: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val instructions: String,
    val enabledByDefault: Boolean = true,
)
