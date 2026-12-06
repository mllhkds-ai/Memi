package com.memi.agent.intention

import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt

internal object IntentionExtractionPrompt {

    fun build(transcript: String, knownSubjects: List<String>): LlmPrompt {
        val system = buildString {
            appendLine("你在为长期陪伴型助手提炼「关于用户的长期规律」，输出严格的 JSON，不要任何多余文字。")
            appendLine()
            appendLine("只提炼两类，务必克制、宁缺毋滥：")
            appendLine("- preference：用户表现出但不一定明说的稳定倾向（例如总选靠窗位、讨厌被催促）。")
            appendLine("- routine：特定场景下反复出现的习惯（例如出差前会整理资料、睡前会复盘）。")
            appendLine()
            appendLine("判定标准：")
            appendLine("1. 必须是稳定倾向或重复模式，一次性的随口之言不要记。")
            appendLine("2. 只在原文有明确依据时提炼，禁止推测、禁止编造。")
            appendLine("3. statement 用「用户……」开头的简短第三人称陈述，不超过 30 字。")
            appendLine("4. subject 是该规律的短标签，不超过 8 字。")
            appendLine("5. contexts 是适用情境标签数组，最多 3 个；没有就给空数组。")
            appendLine("6. confidence 取 0~1，证据越明确越高，默认不超过 0.8。")
            appendLine("7. 若新内容与已知规律的 subject 语义相反（如从喜欢变成讨厌），填 contradicts 为该已知 subject，否则留空。")
            appendLine()
            appendLine("输出格式：")
            appendLine("{\"items\":[{\"type\":\"preference\",\"subject\":\"靠窗位\",\"statement\":\"用户偏好靠窗的座位\",\"contexts\":[\"乘车\"],\"confidence\":0.75,\"contradicts\":\"\"}]}")
            appendLine("没有可提炼内容时输出 {\"items\":[]}")
            if (knownSubjects.isNotEmpty()) {
                appendLine()
                appendLine("已知规律标签（仅用于判断 contradicts，不要重复输出）：${knownSubjects.joinToString("、")}")
            }
        }
        return LlmPrompt(
            system = system,
            messages = listOf(LlmMessage(role = "user", content = transcript.takeLast(4000))),
            label = "intention-extract",
        )
    }
}
