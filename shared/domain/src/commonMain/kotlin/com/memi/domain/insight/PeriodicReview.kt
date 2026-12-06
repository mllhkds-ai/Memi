package com.memi.domain.insight

/**
 * 周/月回顾：只用端内对话与记忆，不读系统数据。
 * 返回一段可以直接显示的信，不需要模型也能工作。
 */
interface PeriodicReviewSource {
    suspend fun weekly(): String

    suspend fun monthly(): String
}
