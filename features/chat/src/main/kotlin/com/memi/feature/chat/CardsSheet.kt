package com.memi.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memi.domain.model.ActionCardBoard
import com.memi.domain.model.ActionCardEntry
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.expiredIfDue
import com.memi.domain.model.ProactiveKind
import com.memi.domain.model.ProactiveSuggestion
import com.memi.ui.theme.LocalAssistantName
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.util.formatRelative

/**
 * 「事件」：聊天里那些散落的回执卡，收在一处。
 *
 * 为什么不是把卡片从聊天里搬走：卡片出现在对话流里是有意义的——它紧跟着那句
 * "好，我盯着时间"，读起来是「她说完又递了张单子」。问题是聊上几天之后，
 * 想找"那个日程到底写没写"就得一路翻。
 *
 * 所以这里做的是**另一个视角**，不是替代：同一批卡片按「要不要你动手」重排。
 * 动作仍然走聊天页那一套（同一个回调、同一份落库逻辑），两边不会各说各话。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CardsSheet(
    messages: List<ChatMessage>,
    onDismiss: () -> Unit,
    onAction: (messageId: String, action: CardAction) -> Unit,
    /** 主动建议（她主动找你的事）。和回执卡放一起，才算一个「收件箱」。 */
    suggestions: List<ProactiveSuggestion> = emptyList(),
    onActSuggestion: (String) -> Unit = {},
    onDismissSuggestion: (String) -> Unit = {},
    onCompleteSuggestion: (String) -> Unit = {},
    /** 正在确认上一张卡时把按钮一起收起来，避免连点两次写入。 */
    busy: Boolean = false,
) {
    val assistantName = LocalAssistantName.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        val now = remember(messages) { System.currentTimeMillis() }
        val sections = remember(messages, now) { ActionCardBoard.sectioned(messages, now) }
        val waiting = sections.pending.size + suggestions.size
        val total = sections.total + suggestions.size
        Column(modifier = Modifier.fillMaxSize()) {
            CardsHeader(total = total, pending = waiting)
            if (suggestions.isEmpty() && sections.isEmpty) {
                CardsEmpty()
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = MemiDimens.ScreenGutter,
                        end = MemiDimens.ScreenGutter,
                        bottom = 32.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (suggestions.isNotEmpty()) {
                        item(key = "section-suggestions") {
                            SectionHeader("${assistantName}提醒你的事", suggestions.size)
                        }
                        items(suggestions, key = { "suggestion-${it.id}" }) { suggestion ->
                            SuggestionCard(
                                suggestion = suggestion,
                                onAct = {
                                    if (suggestion.kind == ProactiveKind.PROMISE_DUE) {
                                        onCompleteSuggestion(suggestion.id)
                                    } else {
                                        onActSuggestion(suggestion.id)
                                    }
                                },
                                onDismiss = { onDismissSuggestion(suggestion.id) },
                            )
                        }
                    }
                    section("等你决定", sections.pending, now, busy, onAction)
                    section("正在进行", sections.running, now, busy, onAction)
                    section("已经办过", sections.history, now, busy, onAction)
                }
            }
        }
    }
}

/** 一条主动建议：她先开口的事，动作和页头横幅里那套一致。 */
@Composable
private fun SuggestionCard(
    suggestion: ProactiveSuggestion,
    onAct: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = suggestion.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = suggestion.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = MemiTextAlpha.Secondary),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("知道了", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                    onClick = onAct,
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (suggestion.kind == ProactiveKind.PROMISE_DUE) "做完了" else "聊一聊",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun CardsHeader(total: Int, pending: Int) {
    val assistantName = LocalAssistantName.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = MemiDimens.ScreenGutter,
                end = MemiDimens.ScreenGutter,
                top = 4.dp,
                bottom = 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "事件",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = when {
                    pending > 0 -> "$pending 件事等你点头，一共记着 $total 件"
                    total == 0 -> "${assistantName}替你办过的事会收在这里"
                    else -> "一共记着 $total 件，都不用你现在动手"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CardsEmpty() {
    val assistantName = LocalAssistantName.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(56.dp))
        Icon(
            imageVector = Icons.Rounded.FilterNone,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "这里会收着${assistantName}替你办过的事",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "跟${assistantName}说「十分钟后提醒我喝水」，或者「明天下午三点帮我约牙医」。" +
                "提醒、待确认的日程、标成完成的约定，都会出现在这儿。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** 分组标题，附带条数。 */
@Composable
private fun SectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

/** LazyColumn 的一个分组；空分组直接不出现，避免一堆"暂无"。 */
private fun LazyListScope.section(
    title: String,
    entries: List<ActionCardEntry>,
    now: Long,
    busy: Boolean,
    onAction: (String, CardAction) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = "section-$title") {
        SectionHeader(title, entries.size)
    }
    items(entries, key = { it.message.id }) { entry ->
        // 过期判定和落库用同一套规则，避免"页面上还能点、库里已经过期"。
        val payload = entry.payload.expiredIfDue(now)
        val actionable = !busy &&
            payload.state != ActionCardState.EXPIRED &&
            payload.actions.isNotEmpty()
        Column {
            Text(
                text = formatRelative(entry.occurredAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
            )
            ActionCardMessage(
                payload = payload,
                enabled = actionable,
                onAction = { action -> onAction(entry.message.id, action) },
            )
        }
    }
}
