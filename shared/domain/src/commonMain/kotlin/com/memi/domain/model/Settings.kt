package com.memi.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class AppSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val temperature: Float = 0.8f,
    val hasApiKey: Boolean = false,
    /** 思考模式：关闭更快更省，陪伴对话默认关。 */
    val enableThinking: Boolean = false,
    /** 已保存的 Key 绑定的主机；换地址后必须重新填 Key，避免密钥被改地址带走。 */
    val keyHost: String? = null,
    /** 首次启动的三步引导是否已完成（完成或跳过后不再打扰）。 */
    val onboardingCompleted: Boolean = false,
    /** 新回复生成后自动朗读；默认关闭，避免公共场合突然出声。 */
    val autoPlayTts: Boolean = false,
) {
    companion object {
        // DeepSeek 官方 base_url；/v1 只是 OpenAI 兼容写法，与模型版本无关。
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_MODEL = "deepseek-flash"
    }
}

object ContextBudget {
    const val MAX_ACTIVE_SKILLS = 2
    const val MAX_SKILL_INSTRUCTION_CHARS = 240
    const val MAX_WORKING_TURNS = 8
    const val MAX_MEMORY_CARDS = 10
    const val MEMORY_TOKEN_BUDGET = 900
    const val MAX_MEMORY_CARD_CHARS = 120
    const val MAX_REPLY_CHARS = 320
}
