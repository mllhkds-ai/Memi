package com.memi.domain.model

import kotlinx.serialization.Serializable

/**
 * 记忆的五个层次，也是「她怎么想你」的五个角度。
 *
 * 这里的 label 会直接出现在记忆页的筛选和卡片上，所以写的是人话，不是存储术语：
 * 用户看到的应该是「你最近的样子」「关于你的」「一起经历的」，
 * 而不是「短期记忆 L1」「语义记忆 L3」。技术分层留在 name 里给代码用。
 */
enum class MemoryLayer(val label: String) {
    SHORT_TERM("最近的你"),
    EPISODIC("一起经历的"),
    SEMANTIC("关于你的"),
    RELATIONSHIP("你们之间"),
    AUTOBIOGRAPHICAL("走过的日子"),
}

enum class MemoryCategory {
    PREFERENCE,
    FACT,
    EVENT,
    PROMISE,
    EMOTION,
    SUMMARY,
    OTHER,
}

enum class MemoryStatus { ACTIVE, FADED, ARCHIVED }

/**
 * 一条记忆。
 *
 * 关键在于它不是日志，是**会被修正的认知**：
 * - [evidenceCount] 记录「这件事被说过/被确认过几次」，重复提及会强化而不是新增；
 * - [lastSeenAt] 是「最近一次听到」的时间，和 [lastAccessedAt]（最近一次被想起）分开，
 *   前者决定这条还成不成立，后者决定它容不容易再浮上来；
 * - [importance] 由模型在抽取时给，也会被强化与衰减推动，不再是写死的常量。
 */
@Serializable
data class MemoryItem(
    val id: String,
    val layer: MemoryLayer,
    val category: MemoryCategory,
    val content: String,
    val keywords: List<String> = emptyList(),
    val importance: Float = 0.5f,
    val emotionalValence: Float = 0f,
    val createdAt: Long,
    val lastAccessedAt: Long = createdAt,
    val accessCount: Int = 0,
    val ttlAt: Long? = null,
    val status: MemoryStatus = MemoryStatus.ACTIVE,
    val sessionId: String? = null,
    /** 同一件事被重复提到/被确认的次数。1 表示只听过一次。 */
    val evidenceCount: Int = 1,
    /** 最近一次从对话里听到这件事的时间；只有重复出现才会往前推。 */
    val lastSeenAt: Long = createdAt,
) {
    /** 是否属于那类「不该被衰减」的锚点：约定、关系、自传。 */
    val isAnchor: Boolean
        get() = category == MemoryCategory.PROMISE ||
            layer == MemoryLayer.RELATIONSHIP ||
            layer == MemoryLayer.AUTOBIOGRAPHICAL

    /** 这件事有多牢靠：听过一次和听过五次不是一回事。 */
    val confidence: Float
        get() = (importance * 0.7f + (evidenceCount.coerceAtMost(6) / 6f) * 0.3f).coerceIn(0f, 1f)
}

/** 注入 Prompt 的记忆卡片，控制篇幅，避免把原文整段塞进上下文。 */
data class MemoryDigest(
    val id: String,
    val layer: MemoryLayer,
    val content: String,
    val importance: Float,
    val score: Float = 0f,
)

/** 一次整理留下的「最近的你」——滚动重写，不随轮次无限堆叠。 */
data class SessionDigest(
    val memoryId: String,
    val sessionId: String,
    val text: String,
    val importance: Float,
    val valence: Float,
    val updatedAt: Long,
    val evidenceCount: Int = 1,
)

/** 面向用户展示时把冷冰冰的第三人称改写成第二人称。 */
fun String.userFacing(): String = replace("用户", "你")

fun MemoryItem.userFacingContent(): String = content.userFacing()

/** 写入向量索引时使用的文本：正文 + 关键词，避免只依赖分词后的正文。 */
fun MemoryItem.embeddingText(): String =
    if (keywords.isEmpty()) content else content + " " + keywords.joinToString(" ")
