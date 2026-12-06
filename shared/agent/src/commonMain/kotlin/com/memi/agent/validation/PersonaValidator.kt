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
        // 原来这里数的是关键词：只要出现「陪 / 在意 / 专业 / 信任 / 热线 / 一起」之一就算过。
        // 于是「我听见了。这话我不当没听见……打 12356，那边有人接」这种合格回复被判不合格，
        // 触发一次重写；重写也没命中那几个词，最后降级成模板——每一条危机消息都变成同一段罐头话。
        // 现在查的是**有没有真的指出路**：要么给热线/急诊，要么让人去找身边能说话的人。
        if (plan.strategy == ReplyStrategy.SAFETY_SUPPORT) {
            val hasCrisisLine = listOf("12356", "120", "热线", "急诊", "医院").any { it in trimmed }
            val hasSomeone = listOf("信得过", "信任", "找人", "家里人", "朋友", "身边").any { it in trimmed }
            if (!hasCrisisLine && !hasSomeone) {
                issues += "危机场景要给出现实的出路：身边的人，或者 12356 这类热线"
            }
        }

        return ValidationResult(passed = issues.isEmpty(), issues = issues)
    }

    fun safeFallback(
        persona: PersonaCore,
        plan: ReplyPlan,
        perception: PerceptionResult,
    ): String = when (plan.strategy) {
        ReplyStrategy.SAFETY_SUPPORT ->
            // 这条是模型两次都没过校验时的兜底，用户可能只看到这一句，
            // 所以「当真接住」和「给现实出路」都得在里面，同时别写成热线公告。
            "谢谢你愿意说。我很在意你现在这样。别一个人扛，先找个你信任的人说一声；" +
                "身边一时没人，就打 12356（心理援助热线），那边有人接。"

        ReplyStrategy.COMFORT -> "嗯，我在。今天辛苦了，要不要慢慢跟我说说？"

        ReplyStrategy.RECALL -> "我记得你提过一些相关的事，不过这会儿我更想先听你说。"

        ReplyStrategy.CELEBRATE -> "真好，我替你高兴。快跟我讲讲发生了什么。"

        else -> "我在听，你慢慢说。"
    }
}
