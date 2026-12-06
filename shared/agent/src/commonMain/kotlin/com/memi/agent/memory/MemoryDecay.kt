package com.memi.agent.memory

import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.MemoryRepository
import com.memi.agent.support.attempt
import kotlin.math.pow

/**
 * 遗忘不是删除，是「越来越想不起来」。
 *
 * 一条再没被提起过的小事，分量会随日子慢慢下沉；沉到某个位置之后不再进入召回，
 * 但还留在本地，用户翻记忆时仍能看到它淡出的样子。真正删掉只发生在很久以后，
 * 且只删「已经淡出」的那些，避免本地库只增不减。
 *
 * 约定、关系、自传是锚点，不参与衰减：她把答应过的事忘了，比记不住一句闲话严重得多。
 */
class MemoryDecay(
    private val memoryRepository: MemoryRepository,
    private val time: TimeProvider,
) {

    data class SweepReport(
        val decayed: Int = 0,
        val faded: Int = 0,
        val pruned: Int = 0,
    )

    suspend fun sweep(): SweepReport {
        val now = time.nowMillis()
        val items = runCatching { memoryRepository.forMaintenance(now) }.getOrDefault(emptyList())
        if (items.isEmpty()) return SweepReport()

        var decayed = 0
        var faded = 0
        for (item in items) {
            if (item.status != MemoryStatus.ACTIVE) continue
            if (item.isAnchor) continue
            // 「最近的你」是当下印象，不是待淡出的事实：她隔了一个月回来，
            // 该看到的是"我最近记得的你"，而不是一片空白。
            if (item.category == MemoryCategory.SUMMARY) continue
            // 只听过一次的事情衰减得快；反复出现过的事情掉得慢，这是「常想起」的物理含义。
            val idleDays = (now - item.lastSeenAt).coerceAtLeast(0L) / DAY_MILLIS
            if (idleDays < GRACE_DAYS) continue
            val stability = 1f + (item.evidenceCount - 1).coerceAtMost(8) * 0.6f
            val factor = DECAY_PER_DAY.pow((idleDays - GRACE_DAYS + 1) / stability)
            val next = (item.importance * factor).coerceAtLeast(0.02f)
            if (item.importance - next < 0.004f) continue

            val nextStatus = if (next < FADE_THRESHOLD && idleDays >= FADE_DAYS) {
                MemoryStatus.FADED
            } else {
                MemoryStatus.ACTIVE
            }
            memoryRepository.updateLifecycle(item.id, next, nextStatus)
            decayed++
            if (nextStatus == MemoryStatus.FADED && item.status == MemoryStatus.ACTIVE) faded++
        }

        // 淡出很久的才真正清掉；锚点层永远保留。
        val staleIds = items
            .filter { it.status == MemoryStatus.FADED }
            .filter { it.layer != MemoryLayer.AUTOBIOGRAPHICAL }
            .filter { now - it.lastSeenAt > PRUNE_AFTER_MILLIS }
            .take(MAX_PRUNE_PER_SWEEP)
            .map { it.id }
        if (staleIds.isNotEmpty()) attempt { memoryRepository.deleteMany(staleIds) }

        return SweepReport(decayed = decayed, faded = faded, pruned = staleIds.size)
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
        /** 前两天不动它：刚说的事不该一觉醒来就变淡。 */
        const val GRACE_DAYS = 2L
        /** 每天乘 0.985，一个月大约掉三分之一，是能感觉到「慢慢模糊」的速度。 */
        const val DECAY_PER_DAY = 0.985f
        const val FADE_THRESHOLD = 0.24f
        /** 至少要闲置这么久才允许淡出，避免一条不重要但很新的事直接消失。 */
        const val FADE_DAYS = 14L
        const val PRUNE_AFTER_MILLIS = 90L * DAY_MILLIS
        const val MAX_PRUNE_PER_SWEEP = 200
    }
}
