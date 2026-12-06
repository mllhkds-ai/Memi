package com.memi.domain.repository

import kotlinx.coroutines.flow.StateFlow

enum class VectorIndexState { INITIALIZING, READY, UNAVAILABLE }

data class VectorIndexStatus(
    val state: VectorIndexState = VectorIndexState.INITIALIZING,
    val backend: String = "sqlite-vec",
    val dimension: Int = 384,
    val detail: String? = null,
)

data class VectorMatch(
    val memoryId: String,
    val distance: Float,
)

/**
 * 端侧向量索引。Android 首版由 sqlite-vec 0.1.9 + BundledSQLiteDriver 实现，
 * 未来 iOS 换 NativeSQLiteDriver 即可复用同一接口。
 */
interface MemoryVectorIndex {
    val status: StateFlow<VectorIndexStatus>

    suspend fun initialize(): Boolean

    suspend fun upsert(memoryId: String, vector: FloatArray): Boolean

    suspend fun remove(memoryId: String)

    suspend fun search(query: FloatArray, limit: Int): List<VectorMatch>

    suspend fun count(): Int

    suspend fun clear()
}
