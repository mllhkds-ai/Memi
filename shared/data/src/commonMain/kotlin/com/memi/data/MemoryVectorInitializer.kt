package com.memi.data

import com.memi.domain.model.EmbeddingModel
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.embeddingText
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.MemoryVectorIndex

/**
 * 启动时补齐历史记忆的向量。写入路径已即时建索引，
 * 这里只负责老数据/模型切换后的回填。
 */
class MemoryVectorInitializer(
    private val memoryRepository: MemoryRepository,
    private val embeddingModel: EmbeddingModel,
    private val vectorIndex: MemoryVectorIndex,
) {
    suspend fun ensureIndexed(): Int {
        if (!vectorIndex.initialize()) return 0
        val items = memoryRepository.all().filter { it.status == MemoryStatus.ACTIVE }
        if (items.isEmpty()) return 0
        if (vectorIndex.count() >= items.size) return 0

        var indexed = 0
        items.forEach { item ->
            val vector = runCatching { embeddingModel.embed(item.embeddingText()) }.getOrNull()
                ?: return@forEach
            val stored = runCatching { vectorIndex.upsert(item.id, vector) }.getOrDefault(false)
            if (stored) indexed++
        }
        return indexed
    }
}
