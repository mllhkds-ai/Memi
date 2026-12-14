package com.memi.agent.routing

import com.memi.agent.perception.Intent
import com.memi.agent.skill.BuiltInSkills
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.MessageRole
import com.memi.domain.model.PersonaDraft
import com.memi.domain.skill.SkillManifest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 云端短分类（语义路由）。
 *
 * 定位：规则之后的兜底层，不是替代品。调用方只在「规则没命中」时才问它；
 * 它自己也会在任何异常 / 超时 / 低置信度 / 非法输出时返回 null，
 * 让调用方保持原来的行为。整条链路没有它也能跑。
 */
class SemanticRouter(
    private val languageModel: LanguageModel,
    private val skills: List<SkillManifest> = BuiltInSkills.all,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MS,
    private val confidenceThreshold: Float = DEFAULT_CONFIDENCE,
    private val onDecision: (RouteDecision) -> Unit = {},
) {

    suspend fun route(
        text: String,
        recent: List<Pair<MessageRole, String>>,
        nowMillis: Long,
        enabledSkillIds: Set<String>? = null,
        assistantName: String = PersonaDraft.DEFAULT_NAME,
    ): RouteDecision? {
        if (text.isBlank() || !languageModel.isConfigured) return null
        val catalog = routableSkills(enabledSkillIds)
        if (catalog.isEmpty()) return null
        val allowedTools = RoutedToolPolicy.allowedTools(enabledSkillIds)

        val prompt = RoutePrompt.build(
            text = text,
            recent = recent,
            nowMillis = nowMillis,
            skills = catalog,
            allowedTools = allowedTools,
            assistantName = assistantName,
        ).copy(label = "route")
        val raw = withTimeoutOrNull(timeoutMillis) {
            runCatching { languageModel.complete(prompt, temperature = 0f) }.getOrNull()
        } ?: return null

        val parsed = RouteParser.parse(raw) ?: return null
        val decision = toDecision(parsed, enabledSkillIds, allowedTools) ?: return null
        runCatching { onDecision(decision) }
        return decision
    }

    private fun toDecision(
        raw: RawRoute,
        enabledSkillIds: Set<String>?,
        allowedTools: Set<RoutedTool>,
    ): RouteDecision? {
        if (raw.confidence < confidenceThreshold) return null

        val intent = Intent.entries.firstOrNull { it.name == raw.intent } ?: Intent.SMALL_TALK
        val allowedIds = routableSkills(enabledSkillIds).map { it.id }.toSet()
        val skillIds = raw.skillIds
            .map { it.trim() }
            .filter { it in allowedIds }
            .distinct()
            .take(MAX_ROUTED_SKILLS)

        val routedTool = RoutedTool.fromId(raw.toolId)
        // 菜单里没给的工具有两种可能：技能被关了，或者模型自己编的。两种都不能执行。
        val toolAllowed = routedTool != null && routedTool in allowedTools
        val timer = if (toolAllowed && routedTool == RoutedTool.TIMER) {
            raw.timerTimeExpr
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_TIME_EXPR_CHARS }
                ?.let {
                    RoutedTimerArgs(
                        timeExpr = it,
                        label = raw.label
                            ?.trim()
                            ?.take(MAX_LABEL_CHARS)
                            ?.takeIf { label -> label.isNotEmpty() },
                    )
                }
        } else {
            null
        }
        // timer 缺参数就整条丢弃工具，但保留 intent/skills，别把整次分类作废。
        val tool = when {
            !toolAllowed -> null
            routedTool == RoutedTool.TIMER && timer == null -> null
            else -> routedTool
        }

        return RouteDecision(
            intent = intent,
            skillIds = skillIds,
            tool = tool,
            timer = timer,
            confidence = raw.confidence,
            reason = raw.reason?.take(MAX_REASON_CHARS) ?: "llm",
        )
    }

    /**
     * 写日历相关的技能永远不进分类器：那条路径必须由规则解析 + 用户确认完成，
     * 否则一次误判就能绕过 HITL。
     */
    private fun routableSkills(enabledSkillIds: Set<String>?): List<SkillManifest> =
        skills.filter { skill ->
            skill.id != CALENDAR_WRITE_SKILL_ID &&
                (enabledSkillIds?.contains(skill.id) ?: skill.enabledByDefault)
        }

    private companion object {
        const val CALENDAR_WRITE_SKILL_ID = "calendar_write"

        /** 800ms 是体验与准确率的折中：超时就当没分类，规则继续跑。 */
        const val DEFAULT_TIMEOUT_MS = 800L
        const val DEFAULT_CONFIDENCE = 0.55f
        const val MAX_ROUTED_SKILLS = 2
        const val MAX_LABEL_CHARS = 20
        const val MAX_TIME_EXPR_CHARS = 40
        const val MAX_REASON_CHARS = 40
    }
}
