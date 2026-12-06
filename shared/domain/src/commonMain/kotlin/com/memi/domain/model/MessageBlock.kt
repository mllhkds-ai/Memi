package com.memi.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.memi.domain.tool.CalendarEventDraft

/**
 * 一条消息的内容块。
 *
 * 老数据没有 blocks：读取时按「单个 [Text]」处理，所以记忆抽取、朗读、巩固这些
 * 只认文本的链路不需要知道多形态的存在。写入时由 [ChatMessages] 的工厂保证
 * `content` 与 `blocks` 同源，不允许两处各写一半。
 */
@Serializable
sealed interface MessageBlock {

    @Serializable
    @SerialName("text")
    data class Text(val text: String) : MessageBlock

    /** 本地图片。path 是相对 filesDir 的路径，出设备必须经过用户显式同意。 */
    @Serializable
    @SerialName("image")
    data class Image(
        val path: String,
        val width: Int,
        val height: Int,
        val mime: String = "image/jpeg",
    ) : MessageBlock

    /** 预置贴纸，id 必须落在封闭集合里；无效 id 由 UI 层静默忽略。 */
    @Serializable
    @SerialName("sticker")
    data class Sticker(val id: String) : MessageBlock

    /** 动作回执卡。状态可变，但只允许改状态相关字段。 */
    @Serializable
    @SerialName("card")
    data class ActionCard(val card: ActionCardPayload) : MessageBlock
}

@Serializable
enum class ActionCardKind {
    CALENDAR_WRITE,
    TIMER,
    GOAL_DONE,
    CALENDAR_QUERY,
    DAILY_REVIEW,
}

@Serializable
enum class ActionCardState {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELLED,
    EXPIRED,
}

@Serializable
enum class CardAction {
    CONFIRM,
    CANCEL,
    VIEW_CALENDAR,
    CANCEL_TIMER,
    OPEN_REVIEW,
    /** 失败了再来一次。只给「参数还留着」的卡片用，没有参数的失败只能让用户重说一遍。 */
    RETRY,
}

@Serializable
data class CardField(
    val label: String,
    val value: String,
)

/**
 * 卡片的全部呈现信息。不引用任何 Android 类型，UI 层只负责画。
 * `refId` 是动作句柄（eventId / notificationId / goalId），按钮靠它找到目标。
 */
@Serializable
data class ActionCardPayload(
    val kind: ActionCardKind,
    val state: ActionCardState,
    /** 她说的那句话，卡片的"口吻"部分。 */
    val title: String,
    val subtitle: String? = null,
    /**
     * 卡片正文的结构化三元组，按重要性排：**事项 > 时间 > 状态**。
     *
     * 以前这些都塞在 [fields] 的"标签: 值"里，读起来像一张表单：
     * "事项 喝水 / 时间 今天 16:45 / 时长 25 分钟"。现在拆成独立字段，
     * UI 才能把「事项」放大、把「时间」和「状态」排成副信息。
     *
     * 全部可空：老卡片没有这些字段，渲染时退回 [fields] 的老样子。
     */
    val subject: String? = null,
    /** 什么时候发生/触发，已经格式化好（「今天 16:45」）。 */
    val timeText: String? = null,
    /** 倒计时文案（「还有 25 分钟」）。只在短提醒上有，避免和"事件持续多久"混淆。 */
    val countdownText: String? = null,
    /**
     * 提醒的真实触发时刻（epoch ms）。
     *
     * [timeText] / [countdownText] 是创建时的快照；有了这个字段，UI 就能按当前时间重算，
     * 跨过午夜后「明天 01:00」会变成「今天 01:00」，倒计时也不会永远停在"还有 25 分钟"。
     * 老卡片没有它，渲染时退回快照。
     */
    val triggerAt: Long? = null,
    val fields: List<CardField> = emptyList(),
    val actions: List<CardAction> = emptyList(),
    val failureReason: String? = null,
    val nextStep: String? = null,
    val refId: String? = null,
    /** 待确认的日历草稿；随卡片落库，重启后仍可继续确认。 */
    val draft: CalendarEventDraft? = null,
    val createdAt: Long = 0L,
    val expiresAt: Long? = null,
)

/**
 * 过了 TTL 的待确认卡，展示与落库都应该按「已过期」处理。
 *
 * 以前只在启动时清算一次：App 一直开着的话，卡片会一直挂着确认按钮，
 * 用户点了才失败。把这段判定收在这里，UI 每次画之前、后台每次清算都用同一套规则，
 * 不会出现"页面上还能点、库里已经过期"的分叉。
 */
fun ActionCardPayload.expiredIfDue(now: Long): ActionCardPayload {
    if (state != ActionCardState.PENDING) return this
    val deadline = expiresAt ?: return this
    if (deadline > now) return this
    return copy(
        state = ActionCardState.EXPIRED,
        title = "这张卡过期了",
        actions = emptyList(),
        failureReason = null,
        nextStep = "要写的话，再跟我说一次",
    )
}
