package com.memi.agent.routing

import com.memi.agent.skill.BuiltInSkills
import com.memi.domain.skill.SkillManifest

/**
 * 工具归谁管、现在能不能用。
 *
 * 之前是两套账：技能开关只影响「哪些技能说明会进提示词」，工具执行完全不看它。
 * 用户在设置里关掉「日程管家」，日程查询照样会跑——这比不执行更糟，
 * 因为用户以为关掉了。
 *
 * 归属关系只写在 [SkillManifest.toolIds] 里，不另建一张表：
 * 以后加一个技能、给它挂上工具，这里自动就管住了。
 * 没有归属技能的工具（倒计时）不受技能开关控制——提醒是通用能力，
 * 不属于任何一类"玩法"，也没有对应的开关可关。
 */
object RoutedToolPolicy {

    private val skills: List<SkillManifest> = BuiltInSkills.all

    /** 这个工具属于哪个技能；没有归属时返回 null。 */
    fun ownerSkillId(tool: RoutedTool): String? =
        skills.firstOrNull { skill -> tool.id in skill.toolIds }?.id

    fun isEnabled(tool: RoutedTool, enabledSkillIds: Set<String>?): Boolean {
        val ownerId = ownerSkillId(tool) ?: return true
        val owner = skills.firstOrNull { it.id == ownerId } ?: return true
        return enabledSkillIds?.contains(ownerId) ?: owner.enabledByDefault
    }

    /**
     * 这一轮允许分类器选择的工具。
     *
     * 关掉的技能对应的工具直接从菜单里拿掉：模型看不到，就不会选；
     * 这比"选了再拦"更省一次误判，也更符合「宁可漏，不要答错」。
     */
    fun allowedTools(enabledSkillIds: Set<String>?): Set<RoutedTool> =
        RoutedTool.entries.filter { isEnabled(it, enabledSkillIds) }.toSet()
}
