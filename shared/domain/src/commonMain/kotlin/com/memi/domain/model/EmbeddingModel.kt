package com.memi.domain.model

/**
 * 端侧 embedding 边界。P1 用确定性的哈希向量打通 sqlite-vec 管线，
 * 后续替换为 EmbeddingGemma 等端侧小模型时只需换实现并重建索引。
 */
interface EmbeddingModel {
    val name: String

    val dimension: Int

    suspend fun embed(text: String): FloatArray?
}
