package com.memi.feature.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memi.agent.card.ActionCardFactory
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.ui.motion.MemiMotion
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlinx.coroutines.delay

/**
 * 动作卡片的唯一画法。
 *
 * 从 ChatScreen 里抽出来是为了让「事件」页能画出和聊天里一模一样的卡：
 * 两处各写一份的话，状态文案、配色、按钮顺序迟早会漂移。
 * 这里只负责画和回调，执行仍在调用方（聊天页或事件页共用同一套动作）。
 */

/** 卡片配色：容器、正文、强调色三件套，全部取自主题，深色模式自动跟着变。 */
private data class CardPalette(
    val container: Color,
    val content: Color,
    val accent: Color,
)

/**
 * 卡片比正文更"重"一点，所以按种类分配低饱和度的容器色：
 * 日历用主色、倒计时用第三色、完成类用次色。
 * 失败/取消走系统语义色，不参与"多彩"——那种时候颜色要说明问题，不是装饰。
 */
@Composable
private fun cardPalette(kind: ActionCardKind, state: ActionCardState): CardPalette {
    val scheme = MaterialTheme.colorScheme
    return when (state) {
        ActionCardState.FAILED -> CardPalette(scheme.errorContainer, scheme.onErrorContainer, scheme.error)
        ActionCardState.CANCELLED, ActionCardState.EXPIRED -> CardPalette(
            container = scheme.surfaceVariant.copy(alpha = MemiTint.Container),
            content = scheme.onSurfaceVariant,
            accent = scheme.outline,
        )
        else -> when (kind) {
            ActionCardKind.TIMER -> CardPalette(
                scheme.tertiaryContainer, scheme.onTertiaryContainer, scheme.tertiary,
            )
            ActionCardKind.GOAL_DONE, ActionCardKind.DAILY_REVIEW -> CardPalette(
                scheme.secondaryContainer, scheme.onSecondaryContainer, scheme.secondary,
            )
            else -> CardPalette(
                scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary,
            )
        }
    }
}

@Composable
internal fun ActionCardMessage(
    payload: ActionCardPayload,
    enabled: Boolean,
    onAction: (CardAction) -> Unit,
    modifier: Modifier = Modifier,
    /** 浮窗里的卡可以单独收起；列表里的卡不需要。 */
    onClose: (() -> Unit)? = null,
) {
    val palette = cardPalette(payload.kind, payload.state)
    // 还挂着的提醒才需要走时钟：跨天/倒计时都按"现在"重算，不用创建时的快照。
    val armedTimer = payload.kind == ActionCardKind.TIMER &&
        payload.state == ActionCardState.SUCCESS &&
        payload.actions.contains(CardAction.CANCEL_TIMER)
    val liveNow = rememberCardNow(if (armedTimer) payload.triggerAt else null)
    val displayTime = payload.triggerAt
        ?.let { triggerAt -> ActionCardFactory.timerTimeText(triggerAt, liveNow) }
        ?: payload.timeText
    val displayCountdown = if (armedTimer) {
        payload.triggerAt
            ?.let { triggerAt -> ActionCardFactory.timerCountdownText(triggerAt, liveNow) }
            ?: payload.countdownText
    } else {
        null
    }
    /*
     * 卡片会从"进行中"变成"成功/失败"：底色、正文色、强调色三件套一起换。
     * 原来是整张卡瞬间变色，像被替换掉一样；现在三色各自过渡 220ms，
     * 状态变化读起来是"这张卡变了"，而不是"换了一张卡"。
     */
    val container by animateColorAsState(
        targetValue = palette.container,
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "cardContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = palette.content,
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "cardContent",
    )
    val accent by animateColorAsState(
        targetValue = palette.accent,
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "cardAccent",
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = contentColor,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 整张卡只有这一小块饱和色：一眼分得清是哪类事，又不至于抢正文。
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    // 转圈 ↔ 结果图标之间淡入淡出：RUNNING 结束时不再"啪"地换掉。
                    AnimatedContent(
                        targetState = if (payload.state == ActionCardState.RUNNING) {
                            null
                        } else {
                            cardIcon(payload.kind, payload.state)
                        },
                        transitionSpec = {
                            fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing))
                                .togetherWith(
                                    fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)),
                                )
                        },
                        label = "cardIcon",
                    ) { icon ->
                        if (icon == null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = accent,
                            )
                        } else {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = accent,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(9.dp))
                Text(
                    text = payload.title,
                    // 她说的那句话降级成"卡片的口吻"：真正要看的是下面的事项。
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                    modifier = Modifier.weight(1f),
                )
                if (onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "收起",
                            modifier = Modifier.size(15.dp),
                            tint = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                        )
                    }
                }
            }
            /*
             * 正文按「事项 > 时间 > 状态」排：
             * 事项是她要替你办的那件事，字号最大；时间是"什么时候"，倒计时跟在后面；
             * 状态放在最后一行——它回答的是"现在到哪一步了"，不是最该先看到的信息。
             */
            payload.subject?.takeIf { it.isNotBlank() }?.let { subject ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subject,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            displayTime?.takeIf { it.isNotBlank() }?.let { time ->
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = buildString {
                            append(time)
                            displayCountdown?.takeIf { it.isNotBlank() }?.let {
                                append(" · ")
                                append(it)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                    )
                }
            }
            // 老卡片没有结构化字段，退回"标签: 值"的旧样子，历史记录不至于变空白。
            if (payload.subject == null && displayTime == null) {
                payload.fields.forEach { field ->
                    Spacer(Modifier.height(4.dp))
                    Row {
                        Text(
                            text = field.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                            modifier = Modifier.width(40.dp),
                        )
                        Text(
                            text = field.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = statusLabel(payload.state),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor(payload.state, accent, contentColor),
            )
            payload.failureReason?.takeIf { it.isNotBlank() }?.let { reason ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = MemiTextAlpha.Secondary),
                )
            }
            payload.nextStep?.takeIf { it.isNotBlank() }?.let { step ->
                Spacer(Modifier.height(3.dp))
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = MemiTextAlpha.Tertiary),
                )
            }
            if (payload.actions.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    payload.actions.forEach { action ->
                        TextButton(
                            onClick = { onAction(action) },
                            enabled = enabled,
                            modifier = Modifier.height(32.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = actionLabel(action),
                                style = MaterialTheme.typography.labelLarge,
                                color = accent,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 卡片状态的一句话。它回答"现在到哪一步了"，不抢事项和时间的位置。 */
private fun statusLabel(state: ActionCardState): String = when (state) {
    ActionCardState.PENDING -> "等你确认"
    ActionCardState.RUNNING -> "正在处理"
    ActionCardState.SUCCESS -> "已经办好"
    ActionCardState.FAILED -> "没办成"
    ActionCardState.CANCELLED -> "已取消"
    ActionCardState.EXPIRED -> "已过期"
}

private fun statusColor(
    state: ActionCardState,
    accent: Color,
    content: Color,
): Color = when (state) {
    ActionCardState.PENDING,
    ActionCardState.RUNNING,
    ActionCardState.FAILED,
    -> accent

    ActionCardState.SUCCESS -> content.copy(alpha = MemiTextAlpha.Secondary)
    ActionCardState.CANCELLED,
    ActionCardState.EXPIRED,
    -> content.copy(alpha = MemiTextAlpha.Tertiary)
}

private fun cardIcon(kind: ActionCardKind, state: ActionCardState): ImageVector = when {
    state == ActionCardState.SUCCESS -> Icons.Rounded.CheckCircle
    state == ActionCardState.FAILED -> Icons.Rounded.ErrorOutline
    kind == ActionCardKind.TIMER -> Icons.Rounded.Timer
    kind == ActionCardKind.CALENDAR_WRITE -> Icons.Rounded.CalendarMonth
    kind == ActionCardKind.GOAL_DONE -> Icons.Rounded.TaskAlt
    else -> Icons.Rounded.AutoAwesome
}

private fun actionLabel(action: CardAction): String = when (action) {
    CardAction.CONFIRM -> "确认写入"
    CardAction.CANCEL -> "取消"
    CardAction.VIEW_CALENDAR -> "查看日历"
    CardAction.CANCEL_TIMER -> "取消提醒"
    CardAction.OPEN_REVIEW -> "回看"
    CardAction.RETRY -> "再试一次"
}

/**
 * 活着的提醒卡自己走一个 30 秒的时钟。
 *
 * 只给还挂着「取消提醒」的卡用：跨过午夜后「明天 01:00」要变成「今天 01:00」，
 * 倒计时也不能一直停在创建时的「还有 22 分钟」。静态卡不参与计时。
 */
@Composable
private fun rememberCardNow(triggerAt: Long?): Long {
    var now by remember(triggerAt) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(triggerAt) {
        if (triggerAt == null) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000L)
        }
    }
    return now
}
