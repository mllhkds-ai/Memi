package com.memi.agent.validation

import com.memi.agent.perception.PerceptionResult
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.domain.model.PersonaCore

data class ValidationResult(
    val passed: Boolean,
    val issues: List<String>,
)

/**
 * 生成后、返回前的轻量一致性校验（规则版）。
 * 不合格 → 重写一次 → 仍不合格 → 安全模板降级。
 */
class PersonaValidator {
    private val assistantPhrases = listOf(
        "作为ai",
        "作为一个ai",
        "人工智能助手",
        "语言模型",
        "ai助手",
        "有什么可以帮您",
        "很高兴为您服务",
        "请问还有什么",
        "我是一个ai",
    )

    fun validate(text: String, persona: PersonaCore, plan: ReplyPlan): ValidationResult {
        val issues = mutableListOf<String>()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) issues += "回复为空"

        val compact = trimmed.lowercase().filterNot { it.isWhitespace() }
        if (assistantPhrases.any { it in compact }) {
            issues += "出现了 AI/客服腔，需要改写成${persona.name}的说话方式"
        }
        // 只在明显超出时才判不合格：留 50% 余量。
        // 原来只留 20%，模型在范围里正常发挥就可能被判"过长"，
        // 触发一次重写——重写出来的往往更僵，等于把"像人"又推回"像客服"。
        // 仍然不设下限：短不是错，为了凑字数硬撑才是。
        val charLimit = plan.maxChars + plan.maxChars / 2
        if (trimmed.length > charLimit) {
            issues += "篇幅过长，需要压缩到 ${plan.maxChars} 字以内"
        }
        val sentenceCount = trimmed.count { it in "。！？!?；;" }.coerceAtLeast(1)
        // 句数同样放宽两档：真人说话本来就爱把一句话断成两三截。
        if (sentenceCount > plan.maxSentences + 2) {
            issues += "句子太多，需要收敛到 ${plan.maxSentences} 句左右"
        }
        val emojiCount = trimmed.count { it.code in 0x1F300..0x1FAFF }
        if (emojiCount > 4) {
            issues += "表情符号过多，收一收"
        }
        if (plan.strategy == ReplyStrategy.SAFETY_SUPPORT &&
            listOf("陪", "在意", "专业", "信任", "热线", "一起").none { it in trimmed }
        ) {
            issues += "危机场景需要更明确的关心和求助建议"
        }

        return ValidationResult(passed = issues.isEmpty(), issues = issues)
    }

    fun safeFallback(
        persona: PersonaCore,
        plan: ReplyPlan,
        perception: PerceptionResult,
    ): String = when (plan.strategy) {
        ReplyStrategy.SAFETY_SUPPORT ->
            "谢谢你愿意告诉我。我很在意你现在的感受，先别一个人扛着，" +
                "可以联系你信任的人，或者当地的心理援助热线。我会在这里陪你。"

        ReplyStrategy.COMFORT -> "嗯，我在。今天辛苦了，要不要慢慢跟我说说？"

        ReplyStrategy.RECALL -> "我记得你提过一些相关的事，不过这会儿我更想先听你说。"

        ReplyStrategy.CELEBRATE -> "真好，我替你高兴。快跟我讲讲发生了什么。"

        else -> "我在听，你慢慢说。"
    }
}
