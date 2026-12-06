package com.memi.agent.routing

/**
 * 调用短分类之前的廉价预判。
 *
 * 陪伴型对话里大部分消息是闲聊和倾诉，这些不需要分类：多一次模型调用只会让首字来得更慢。
 * 所以先用本地信号筛一遍，只有「像请求」的消息才值得花那次调用。
 *
 * 这个门是宁放勿漏的：拿不准就放过去，最坏情况只是多一次分类，
 * 而不是把用户的真实请求悄悄降级成闲聊。
 */
object RouteGate {

    private val ACTION_SIGNALS = listOf(
        "提醒", "叫我", "叫醒", "闹钟", "计时", "倒计时", "定时",
        "日程", "日历", "会议", "开会", "安排", "约", "订", "预约",
        "回顾", "总结", "查", "看看", "记一下", "几点", "多久", "什么时候",
    )

    private val QUESTION_SIGNALS = listOf(
        "吗", "?", "？", "怎么", "什么", "哪", "多少", "为什么",
        "是不是", "能不能", "可不可以", "要不要",
    )

    fun shouldRoute(text: String): Boolean {
        val normalized = text.trim().lowercase()
        if (normalized.isEmpty()) return false
        if (ACTION_SIGNALS.any { it in normalized }) return true
        // 太短的疑问句多半是「在吗」「真的吗」这种闲聊，不值得分类。
        return normalized.length >= MIN_QUESTION_LENGTH && QUESTION_SIGNALS.any { it in normalized }
    }

    private const val MIN_QUESTION_LENGTH = 6
}
