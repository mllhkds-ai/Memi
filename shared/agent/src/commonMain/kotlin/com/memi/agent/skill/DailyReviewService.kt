package com.memi.agent.skill

import com.memi.agent.review.ReviewMaterialBuilder
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.review.ReviewPeriod
import kotlinx.datetime.TimeZone

/**
 * 每日回顾的本地素材：当天轮数 + 新记忆。
 *
 * 与周/月回顾共用 [ReviewMaterialBuilder]：轮次按 turnId 去重，连发的几条消息只算一轮。
 */
class DailyReviewService(
    private val conversationRepository: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    private val builder = ReviewMaterialBuilder(
        conversationRepository = conversationRepository,
        memoryRepository = memoryRepository,
        time = time,
        zone = zone,
    )

    suspend fun build(excludeMessageId: String? = null): String {
        val material = builder.build(
            period = ReviewPeriod.DAY,
            excludeMessageId = excludeMessageId,
            includeLifeData = false,
        )
        val topMemory = material.topMemory

        return when {
            material.userTurns == 0 && material.newMemories == 0 ->
                "今天还很安静，我们还没怎么聊。现在想从哪一件小事说起？"

            material.userTurns == 0 ->
                "今天还没怎么聊天，但我收好了 ${material.newMemories} 件小事" +
                    (if (topMemory != null) "，比如「$topMemory」。" else "。") +
                    "不用急着总结，能好好过完今天就很不错。"

            else -> buildString {
                append("今天你和我聊了 ${material.userTurns} 轮")
                if (material.newMemories == 0) {
                    append("，虽然没留下什么新记忆，但我都记着。")
                } else {
                    append("，也让我记住了 ${material.newMemories} 件新小事。")
                    if (topMemory != null) append("其中一件是「$topMemory」。")
                }
                append("不用急着总结，能好好过完今天就很不错。今晚想留一句什么给自己？")
            }
        }
    }
}
