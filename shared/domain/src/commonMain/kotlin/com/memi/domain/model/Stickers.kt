package com.memi.domain.model

/**
 * 预置贴纸的封闭集合。
 *
 * id 是唯一稳定标识：落库、提示词、UI 绘制都只认 id。
 * 模型只能从这张表里挑，写出表外的 id 由解析层丢弃、UI 静默忽略——
 * 贴纸如果能自由生成，模型会造出「[[s:一个开心的猫猫]]」这种东西，界面上什么都画不出来。
 *
 * [glyph] 用系统 emoji 呈现，不引入图片资源；[meaning] 会原样进提示词，
 * 是模型判断「这张贴纸此刻合不合适」的唯一依据，所以要写得像人的直觉而不是标签。
 */
data class StickerSpec(
    val id: String,
    val glyph: String,
    val label: String,
    /** 给模型看的适用时机，一句话，不要写成枚举说明。 */
    val meaning: String,
)

object Stickers {

    const val DEFAULT_ID = "hug"

    val all: List<StickerSpec> = listOf(
        StickerSpec("hug", "🤗", "抱抱", "想抱抱对方、给对方安慰的时候"),
        StickerSpec("cheer", "🎉", "欢呼", "替对方高兴、想一起庆祝的时候"),
        StickerSpec("heart", "🩷", "比心", "喜欢、心里软了一下、想说喜欢的时候"),
        StickerSpec("laugh", "😂", "笑出声", "真的被逗笑了、觉得好笑的时候"),
        StickerSpec("sad", "🥺", "委屈", "自己也跟着难过、心疼对方的时候"),
        StickerSpec("angry", "😤", "小生气", "替对方抱不平、有点小脾气的时候"),
        StickerSpec("sulky", "😒", "别扭", "嘴硬、有点小别扭又不想承认的时候"),
        StickerSpec("sleepy", "😴", "困了", "犯困、想睡了、该休息了的时候"),
        StickerSpec("shock", "😮", "惊讶", "没想到、吃惊、想追问细节的时候"),
        StickerSpec("think", "🤔", "琢磨", "在想一件事、有点拿不准的时候"),
        StickerSpec("ok", "👌", "好的", "答应下来、没问题、包在我身上的时候"),
        StickerSpec("wave", "👋", "挥手", "打招呼或者说再见的时候"),
        StickerSpec("thanks", "🙏", "谢谢", "对方帮了自己、想道谢的时候"),
        StickerSpec("miss", "🥰", "想你", "想对方了、有点黏人的时候"),
    )

    private val byId: Map<String, StickerSpec> = all.associateBy { it.id }

    /** 表外的 id 返回 null：调用方自己决定丢弃还是忽略。 */
    fun byId(id: String?): StickerSpec? = id?.let { byId[it] }

    fun isValid(id: String?): Boolean = byId(id) != null

    /** 提示词里的清单：只给 id 和适用时机，glyph 是画给人看的，模型不需要。 */
    fun promptCatalog(): String = all.joinToString("\n") { "- ${it.id}：${it.meaning}" }
}
