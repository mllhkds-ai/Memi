package com.memi.domain.model

import kotlinx.serialization.Serializable

/**
 * 一段日子的回忆。
 *
 * 它不是消息列表的另一个入口，而是把共同经历重新读过、归纳之后的叙述：
 * 发生了什么、留下了什么、她因此更明白了什么。
 * 每次整理都会同时沉淀一条自传层记忆，让"过去"真正参与以后的对话。
 */
@Serializable
data class Recollection(
    val id: String,
    val title: String,
    val summary: String,
    val highlights: List<String> = emptyList(),
    val periodStart: Long,
    val periodEnd: Long,
    val messageCount: Int,
    val createdAt: Long,
)
