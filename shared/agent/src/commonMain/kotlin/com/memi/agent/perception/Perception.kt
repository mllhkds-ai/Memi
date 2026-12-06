package com.memi.agent.perception

import com.memi.domain.model.MessageRole
import com.memi.domain.text.TextSignals

enum class Intent {
    GREETING,
    QUESTION,
    SHARE_FEELING,
    MEMORY_QUERY,
    TASK_REQUEST,
    FAREWELL,
    SMALL_TALK,
}

enum class Emotion { JOY, SADNESS, ANXIETY, ANGER, NEUTRAL }

enum class SafetyRisk { NONE, SELF_HARM, MEDICAL }

data class PerceptionResult(
    val intent: Intent,
    val emotion: Emotion,
    val emotionIntensity: Float,
    val keywords: Set<String>,
    val risk: SafetyRisk,
    val rawText: String,
)

interface PerceptionEngine {
    fun analyze(text: String, recent: List<Pair<MessageRole, String>>): PerceptionResult
}

/**
 * P0 规则感知器：零依赖、可离线、毫秒级。
 * 后续替换为端侧小模型时，实现同一个 PerceptionEngine 接口即可。
 */
class RuleBasedPerceptionEngine : PerceptionEngine {

    override fun analyze(text: String, recent: List<Pair<MessageRole, String>>): PerceptionResult {
        val normalized = TextSignals.normalize(text)
        val risk = detectRisk(normalized)
        val emotion = detectEmotion(normalized)
        val intent = detectIntent(text, normalized, emotion, recent)
        val intensity = when {
            risk == SafetyRisk.SELF_HARM -> 0.95f
            "！！" in text || "!!" in text -> 0.85f
            emotion != Emotion.NEUTRAL && (text.count { it in "！!" } > 0) -> 0.75f
            emotion != Emotion.NEUTRAL -> 0.55f
            else -> 0.3f
        }
        return PerceptionResult(
            intent = intent,
            emotion = emotion,
            emotionIntensity = intensity,
            keywords = TextSignals.bigrams(text).take(24).toSet(),
            risk = risk,
            rawText = text,
        )
    }

    private fun detectRisk(normalized: String): SafetyRisk {
        val crisis = listOf("自杀", "自残", "不想活", "活着没意思", "结束生命", "伤害自己", "轻生")
        if (crisis.any { it in normalized }) return SafetyRisk.SELF_HARM
        val medical = listOf("确诊", "吃什么药", "剂量", "诊断", "手术", "病历")
        if (medical.any { it in normalized }) return SafetyRisk.MEDICAL
        return SafetyRisk.NONE
    }

    private fun detectEmotion(normalized: String): Emotion {
        val sad = listOf("难过", "伤心", "想哭", "哭了", "累", "疲惫", "失落", "委屈", "孤独", "崩溃")
        val anxious = listOf("焦虑", "压力", "害怕", "紧张", "担心", "睡不着", "心慌", "不安")
        val angry = listOf("生气", "讨厌", "烦死", "气死", "恼火", "无语", "愤怒")
        val joy = listOf("开心", "高兴", "太好了", "真棒", "好棒", "成功", "顺利", "嘿嘿", "哈哈", "幸福", "太爽了")
        return when {
            sad.any { it in normalized } -> Emotion.SADNESS
            anxious.any { it in normalized } -> Emotion.ANXIETY
            angry.any { it in normalized } -> Emotion.ANGER
            joy.any { it in normalized } -> Emotion.JOY
            else -> Emotion.NEUTRAL
        }
    }

    private fun detectIntent(
        text: String,
        normalized: String,
        emotion: Emotion,
        recent: List<Pair<MessageRole, String>>,
    ): Intent {
        val trimmed = normalized
        val memoryWords = listOf("还记得", "记得", "我说过", "上次", "之前说", "记忆")
        if (memoryWords.any { it in normalized }) return Intent.MEMORY_QUERY

        val greetings = listOf("你好", "hello", "hi", "嗨", "早上好", "早安", "晚上好", "在吗", "在嘛")
        if (greetings.any { trimmed == it || trimmed.startsWith(it) } && text.length <= 8) {
            return Intent.GREETING
        }

        val farewells = listOf("再见", "拜拜", "晚安", "先这样", "回头聊", "下次聊")
        if (farewells.any { it in normalized }) return Intent.FAREWELL

        val taskWords = listOf("帮我", "能不能", "可以帮我", "替我", "提醒我", "帮我记")
        val isQuestion = text.contains("?") || text.contains("？") ||
            listOf("吗", "什么", "为什么", "怎么", "如何", "多少", "哪").any { it in normalized }
        if (taskWords.any { it in normalized } && isQuestion) return Intent.TASK_REQUEST
        if (isQuestion) return Intent.QUESTION

        if (emotion != Emotion.NEUTRAL) return Intent.SHARE_FEELING

        return Intent.SMALL_TALK
    }
}
