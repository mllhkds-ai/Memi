package com.memi.agent.goal

import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt

internal object GoalExtractionPrompt {
    fun build(transcript: String, openTitles: List<String>): LlmPrompt {
        val system = buildString {
            appendLine("你在帮长期陪伴助手整理用户「答应要做、还想完成」的事，输出严格 JSON，不要多余文字。")
            appendLine()
            appendLine("只提炼两类：")
            appendLine("- promise：用户对别人许下的长期承诺，或答应记忆伙伴的事（关键词：答应、说好、约好、我会、打算）。")
            appendLine("- self：用户为自己定的、有完成意味的目标（关键词：我要、我打算、准备、下决心）。")
            appendLine()
            appendLine("严格要求：")
            appendLine("1. 必须是明确要做的一件事，闲聊、想法、已完成的事都不要记。")
            appendLine("2. title 用「给妈妈打电话」这类动宾短语，不超过 20 字，不要带「我」开头。")
            appendLine("3. dueHint 填原文里的时间表达（如「周末」「下周三 3 点」）；没有就填空字符串。")
            appendLine("4. source 填 promise 或 self。note 可留空。")
            appendLine("5. 不要输出已完成或已经做过的事。")
            appendLine("6. 不要提炼一次性的计时、倒计时、闹钟或提醒请求：")
            appendLine("   例如「一分钟后提醒我喝水」「五点半提醒我把衣服洗」「提醒我明天上午十点开会」。")
            appendLine("   这些由计时器/提醒卡片处理，不是长期目标；不要把它们的标签当成目标。")
            appendLine("7. 只有「之后某天还要持续跟进、有完成状态」的承诺或计划才算目标。")
            appendLine()
            appendLine("输出：{\"items\":[{\"title\":\"给妈妈打电话\",\"source\":\"promise\",\"dueHint\":\"周末\",\"note\":\"\"}]}")
            appendLine("没有可提炼内容输出 {\"items\":[]}")
            if (openTitles.isNotEmpty()) {
                appendLine()
                appendLine("已在跟进的事（不要重复输出）：${openTitles.joinToString("、")}")
            }
        }
        return LlmPrompt(
            system = system,
            messages = listOf(LlmMessage(role = "user", content = transcript.takeLast(4000))),
            label = "goal-extract",
        )
    }
}
