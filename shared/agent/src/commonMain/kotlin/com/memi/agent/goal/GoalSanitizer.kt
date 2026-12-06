package com.memi.agent.goal

import com.memi.agent.reminder.ReminderSlotParser
import com.memi.domain.model.GoalSource
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.text.TextSignals
import kotlin.math.abs

/**
 * 清理历史数据里「计时器请求被误当成目标」的记录。
 *
 * 旧版 GoalMiner 会把「一分钟后提醒我喝水」里的「喝水」抽成 OPEN 目标；
 * 计时器已经响过/过期后，它仍会留在「还没做完的事」里。新版已经不再从计时回合
 * 抽取目标，这个 sweep 负责把已经写进去的那批归档掉。
 *
 * 只处理「没有截止时间或已经过期」的目标；未来才到期的目标不动。
 */
class GoalSanitizer(
    private val conversationRepository: ConversationRepository,
    private val goalRepository: GoalRepository,
    private val time: TimeProvider,
) {

    private data class TimerLabel(val text: String, val createdAt: Long)

    suspend fun sweep(): Int {
        val now = time.nowMillis()
        val messages = runCatching { conversationRepository.messagesSince(0L) }
            .getOrDefault(emptyList())
        val timerLabels = messages.asSequence()
            .filter { it.role == MessageRole.USER }
            .mapNotNull { message ->
                val label = ReminderSlotParser.parseRequest(MessageProjection.text(message))?.label
                    ?: return@mapNotNull null
                val compact = compact(label)
                if (compact.length < 2) return@mapNotNull null
                TimerLabel(compact, message.createdAt)
            }
            .toList()
        if (timerLabels.isEmpty()) return 0

        val goals = runCatching { goalRepository.open() }.getOrDefault(emptyList())
        var cleaned = 0
        for (goal in goals) {
            // 只归档「自己定的小事」；答应别人的承诺即使来自提醒也保留。
            if (goal.source != GoalSource.SELF) continue
            val dueAt = goal.dueAt
            if (dueAt != null && dueAt > now) continue
            val title = compact(goal.title)
            if (title.length < 2) continue
            // 只匹配生命周期重叠的计时请求；避免以后同名的新目标被旧提醒误伤。
            val candidates = timerLabels.filter {
                abs(it.createdAt - goal.createdAt) <= MATCH_WINDOW_MS
            }
            if (candidates.none { sameThing(title, it.text) }) continue
            runCatching { goalRepository.setStatus(goal.id, GoalStatus.CANCELLED, null) }
                .onSuccess { cleaned++ }
        }
        return cleaned
    }

    /**
     * 「把衣服洗」和「洗衣服」不是字面包含关系，但字集合一致；
     * 「看拉片直播」和「拉片直播开始了」差一个动词/语气词。
     * 先剥掉这类虚词，再做包含/字集合/相似度判断。
     */
    private fun sameThing(goal: String, label: String): Boolean {
        if (goal == label || label.contains(goal) || goal.contains(label)) return true
        val goalChars = goal.toSet()
        if (goal.length <= 8 && goalChars.size >= 2 && goalChars.all { it in label }) return true
        return TextSignals.similarity(goal, label) >= 0.7f
    }

    private fun compact(text: String): String = TextSignals.normalize(text)
        .filterNot { it in FILLER_CHARS }

    private companion object {
        const val MATCH_WINDOW_MS = 24 * 60 * 60 * 1000L

        /** 只剥单字虚词；不动「开/始/做」这类有实际语义的字。 */
        val FILLER_CHARS = setOf(
            '看', '要', '去', '把', '给', '帮', '我', '的', '了',
            '吧', '呀', '啊', '呢', '记', '得',
        )
    }
}
