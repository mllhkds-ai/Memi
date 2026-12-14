package com.memi.feature.memory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalSource
import com.memi.domain.model.IntentionKind
import com.memi.domain.model.IntentionProfile
import com.memi.domain.model.IntentionStatus
import com.memi.domain.model.MemoryCategory
import com.memi.domain.model.MemoryItem
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.MemoryStatus
import com.memi.domain.model.Recollection
import com.memi.domain.model.userFacingContent
import com.memi.domain.repository.VectorIndexState
import com.memi.ui.components.BalancedColumns
import com.memi.ui.components.BannerSlot
import com.memi.ui.components.EmptyState
import com.memi.ui.components.MemoryLayerBadge
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiHeader
import com.memi.ui.components.MemiPrimaryButton
import com.memi.ui.components.SectionTitle
import com.memi.ui.motion.MemiMotion
import com.memi.ui.motion.rememberLastNonNull
import com.memi.ui.components.TagPill
import com.memi.ui.theme.LocalAssistantName
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import com.memi.ui.util.formatClock
import com.memi.ui.util.formatDay
import com.memi.ui.util.formatRelative
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

/**
 * 宽屏双栏时卡片正文的行数上限。
 *
 * 两栏底部能不能对齐，取决于卡片高度是否可比——瀑布流只能在"整张卡"这个粒度分配，
 * 一张六行的卡配一张两行的卡，怎么排都会差出一截。收口到同一档之后，
 * 剩下的差异由 BalancedColumns 的分配吸收掉。
 */
private const val WIDE_CARD_MAX_LINES = 5

/** 回忆卡的亮点条数上限；这一块是回忆卡高度差异的主要来源。 */
private const val WIDE_CARD_MAX_HIGHLIGHTS = 3

@Composable
fun MemoryRoute(
    onOpenDrawer: (() -> Unit)? = null,
    viewModel: MemoryViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    MemoryScreen(
        state = state,
        onOpenDrawer = onOpenDrawer,
        onSelectTab = viewModel::selectTab,
        onQueryChange = viewModel::onQueryChange,
        onSelectLayer = viewModel::selectLayer,
        onConsolidate = viewModel::consolidate,
        onGenerateRecollection = viewModel::generateRecollection,
        onRequestDelete = viewModel::requestDelete,
        onDismissDelete = viewModel::dismissDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onRequestEdit = viewModel::startEdit,
        onEditChange = viewModel::onEditChange,
        onDismissEdit = viewModel::dismissEdit,
        onConfirmEdit = viewModel::confirmEdit,
        onRequestClearAll = viewModel::requestClearAll,
        onDismissClearAll = viewModel::dismissClearAll,
        onConfirmClearAll = viewModel::confirmClearAll,
        onDismissNotice = viewModel::dismissNotice,
        onDismissError = viewModel::dismissError,
    )
}

@Composable
fun MemoryScreen(
    state: MemoryUiState,
    onSelectTab: (MemoryTab) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectLayer: (MemoryLayer?) -> Unit,
    onConsolidate: () -> Unit,
    onGenerateRecollection: () -> Unit,
    onRequestDelete: (MemoryItem) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onRequestEdit: (MemoryItem) -> Unit,
    onEditChange: (String) -> Unit,
    onDismissEdit: () -> Unit,
    onConfirmEdit: () -> Unit,
    onRequestClearAll: () -> Unit,
    onDismissClearAll: () -> Unit,
    onConfirmClearAll: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissError: () -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
) {
    val assistantName = LocalAssistantName.current
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(3000)
            onDismissNotice()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            delay(3500)
            onDismissError()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        MemiHeader(
            title = "记忆",
            subtitle = "${assistantName}眼里的你，和一起走过的日子",
            onOpenDrawer = onOpenDrawer,
            trailing = {
                if (state.tab == MemoryTab.DETAIL && state.memories.isNotEmpty()) {
                    TextButton(onClick = onRequestClearAll) {
                        Text("清空", style = MaterialTheme.typography.labelMedium)
                    }
                }
            },
        )

        MemoryTabBar(selected = state.tab, onSelect = onSelectTab)

        // 提示条展开/收起而不是瞬间撑开：它上面挤着页头和标签栏，下面是被 weight 挤压的内容区，
        // 直接插入会让整块内容跳一次。
        val notice = rememberLastNonNull(state.notice)
        val error = rememberLastNonNull(state.error)
        BannerSlot(visible = state.notice != null) {
            if (notice != null) {
                Banner(
                    notice,
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        BannerSlot(visible = state.error != null) {
            if (error != null) {
                Banner(
                    error,
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val wide = maxWidth >= MemiDimens.TwoColumnThreshold
            /*
             * 三个视角是同一层级的三块内容，切换时给一点方向感：
             * 往后翻从右侧滑进来，往回翻从左侧，位移只有 1/16 屏宽——够看出方向，又不至于像翻页器。
             * 之前是 `when` 直接换内容，点击瞬间整屏内容全部替换，没有任何过渡。
             */
            AnimatedContent(
                targetState = state.tab,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val direction = if (forward) 1 else -1
                    (
                        fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                            slideInHorizontally(
                                animationSpec = tween(
                                    MemiMotion.ContentEnterMillis,
                                    easing = MemiMotion.StandardEasing,
                                ),
                            ) { width -> direction * width / 16 }
                        ).togetherWith(
                        fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                            slideOutHorizontally(
                                animationSpec = tween(
                                    MemiMotion.ContentExitMillis,
                                    easing = MemiMotion.ExitEasing,
                                ),
                            ) { width -> -direction * width / 16 },
                    )
                },
                label = "memoryTab",
            ) { tab ->
                when (tab) {
                    MemoryTab.UNDERSTAND -> UnderstandingPane(state = state, wide = wide)
                    MemoryTab.EXPERIENCE -> ExperiencePane(
                        state = state,
                        wide = wide,
                        onGenerateRecollection = onGenerateRecollection,
                    )
                    MemoryTab.DETAIL -> DetailPane(
                        state = state,
                        wide = wide,
                        onQueryChange = onQueryChange,
                        onSelectLayer = onSelectLayer,
                        onConsolidate = onConsolidate,
                        onRequestDelete = onRequestDelete,
                        onRequestEdit = onRequestEdit,
                    )
                }
            }
        }
    }

    state.pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = onDismissDelete,
            title = { Text("删掉这条记忆？") },
            text = { Text("「${item.content.take(60)}」删除后不会再被回忆起，也无法恢复。") },
            confirmButton = {
                TextButton(onClick = onConfirmDelete) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDelete) { Text("再想想") }
            },
        )
    }

    state.editing?.let { item ->
        AlertDialog(
            onDismissRequest = onDismissEdit,
            title = { Text("${assistantName}记的是这样") },
            text = {
                Column {
                    Text(
                        text = "如果记得不对，直接改成你现在的样子。${assistantName}会按新的记，不会两条都留着。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = state.editText,
                        onValueChange = onEditChange,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(16.dp),
                        placeholder = { Text(item.userFacingContent()) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmEdit,
                    enabled = state.editText.isNotBlank(),
                ) {
                    Text("改成这样")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissEdit) { Text("算了") }
            },
        )
    }

    if (state.showClearConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearAll,
            title = { Text("清空全部记忆？") },
            text = { Text("${assistantName}会忘记所有记住的小事、偏好和一起经历的日子，对话记录不会被删除。这一步无法撤销。") },
            confirmButton = {
                TextButton(onClick = onConfirmClearAll) {
                    Text("全部清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissClearAll) { Text("取消") }
            },
        )
    }
}

/** 三个视角的切换：懂你 / 经历 / 记得。 */
@Composable
private fun MemoryTabBar(selected: MemoryTab, onSelect: (MemoryTab) -> Unit) {
    val assistantName = LocalAssistantName.current
    val tabs = enumValues<MemoryTab>()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 2.dp),
    ) {
        // 宽屏上不要拉满整行：960dp 的珊瑚色胶囊会盖过页面本身的信息层级。
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                // 三个格子等宽，滑块位置就是"第几格 × 格宽"，不需要额外的布局测量。
                val slot = (maxWidth - 8.dp) / tabs.size
                val indicatorX by animateDpAsState(
                    targetValue = slot * tabs.indexOf(selected),
                    animationSpec = tween(
                        MemiMotion.IndicatorMillis,
                        easing = MemiMotion.StandardEasing,
                    ),
                    label = "tabIndicator",
                )
                val indicatorColor = MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp)
                        /*
                         * 滑块画在容器的 drawBehind 里，而不是塞一个 Box 进去：
                         * 1. 拿得到容器的真实高度，不用猜 36dp，字体放大也不会错位；
                         * 2. 位移值在绘制阶段读，滑动过程中不重组、不重新测量；
                         * 3. 天然画在文字下面，不用处理 z 序。
                         *
                         * 原来的做法是每个格子自己切底色，选中时颜色整块跳过去，像闪了一下。
                         */
                        .drawBehind {
                            drawRoundRect(
                                color = indicatorColor,
                                topLeft = Offset(indicatorX.toPx(), 0f),
                                size = Size(slot.toPx(), size.height),
                                cornerRadius = CornerRadius(size.height / 2f),
                            )
                        },
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        tabs.forEach { tab ->
                            val active = tab == selected
                            val labelColor by animateColorAsState(
                                targetValue = if (active) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                animationSpec = tween(
                                    MemiMotion.ColorMillis,
                                    easing = MemiMotion.StandardEasing,
                                ),
                                label = "tabLabel",
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelect(tab) }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (tab == MemoryTab.UNDERSTAND) {
                                        "${assistantName}懂你"
                                    } else {
                                        tab.label
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = labelColor,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ------------------------------ 她懂你 ------------------------------ */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnderstandingPane(state: MemoryUiState, wide: Boolean) {
    val assistantName = LocalAssistantName.current
    val impression = state.recentImpression
    if (impression == null && state.intentions.isEmpty() && state.goals.isEmpty()) {
        Column(modifier = Modifier.fillMaxSize()) {
            EmptyState(
                title = "还不太了解你",
                subtitle = "多聊几次，${assistantName}会慢慢摸清你的偏好、习惯，也会记住你答应过的事。",
                avatarId = state.personaAvatarId,
                customAvatarPath = state.personaAvatarPath,
            )
        }
        return
    }

    if (wide) {
        // 宽屏按语义分两栏：左边是她记住的你，右边是还悬着的事。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = MemiDimens.ScreenGutter,
                    end = MemiDimens.ScreenGutter,
                    top = 12.dp,
                    bottom = 28.dp,
                ),
        ) {
            if (impression != null) {
                ImpressionCard(impression)
                Spacer(Modifier.height(MemiDimens.SectionGap))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap)) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SectionTitle("${assistantName}慢慢摸清的你")
                    if (state.intentions.isEmpty()) {
                        ColumnHint("还没有特别明显的偏好，多聊几句就会慢慢长出来。")
                    } else {
                        state.intentions.forEach { profile -> IntentionCard(profile) }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SectionTitle("还没做完的事")
                    if (state.goals.isEmpty()) {
                        ColumnHint("没有悬着的约定，也没有正在推进的目标。")
                    } else {
                        state.goals.forEach { goal -> GoalCard(goal) }
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = MemiDimens.ScreenGutter, end = MemiDimens.ScreenGutter, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (impression != null) {
            item(key = "impression") { ImpressionCard(impression) }
        }
        if (state.intentions.isNotEmpty()) {
            item(key = "understand-title") {
                SectionTitle("${assistantName}慢慢摸清的你")
            }
            items(state.intentions, key = { it.id }) { profile ->
                IntentionCard(profile)
            }
        }
        if (state.goals.isNotEmpty()) {
            item(key = "goal-title") {
                SectionTitle("还没做完的事")
            }
            items(state.goals, key = { it.id }) { goal ->
                GoalCard(goal)
            }
        }
    }
}

/**
 * 她自己在心里写的「最近的你」。
 *
 * 这是整套后台整理唯一露脸的地方，所以排版上要像一段真心话，不像一条数据：
 * 用正文字号、宽松行距、不加分数和标签，末尾只用一句小字说明出处。
 */
@Composable
private fun ImpressionCard(item: MemoryItem) {
    val assistantName = LocalAssistantName.current
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "最近的你",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = formatRelative(item.lastSeenAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = item.userFacingContent(),
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "这是${assistantName}自己记的，不是聊天记录。日子变了，这段话也会跟着变。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Secondary),
        )
    }
}

/** 双栏时某一栏还空着，用一句话说明，别留一片空白。 */
@Composable
private fun ColumnHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntentionCard(profile: IntentionProfile) {
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagPill(
                text = profile.kind.label(),
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = profile.confidenceLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = if (profile.status == IntentionStatus.STALE) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.tertiary
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = profile.statement,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (profile.contexts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                profile.contexts.take(4).forEach { context ->
                    TagPill(
                        text = context,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip),
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "出现 ${profile.evidenceCount} 次 · ${formatRelative(profile.lastSeenAt)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

@Composable
private fun GoalCard(goal: Goal) {
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagPill(
                text = goal.source.label(),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = MemiTint.Chip),
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = goal.dueLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(9.dp))
        Text(
            text = goal.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        goal.note?.takeIf { it.isNotBlank() }?.let { note ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/* ------------------------------ 一起经历 ------------------------------ */

@Composable
private fun ExperiencePane(
    state: MemoryUiState,
    wide: Boolean,
    onGenerateRecollection: () -> Unit,
) {
    val assistantName = LocalAssistantName.current
    if (wide) {
        // 宽屏两栏：回忆卡的高低差得厉害，按"前一半 / 后一半"硬切会让一栏拖得很长、
        // 另一栏早早见底；瀑布流网格又只能在整张卡的粒度上分配，残余落差还是一张卡那么高。
        // 交给 BalancedColumns：先量一遍再分配，两栏底部才对得齐。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = MemiDimens.ScreenGutter,
                    end = MemiDimens.ScreenGutter,
                    top = 12.dp,
                    bottom = 28.dp,
                ),
        ) {
            ExperienceHead(state = state, onGenerateRecollection = onGenerateRecollection)
            Spacer(Modifier.height(14.dp))
            if (state.recollections.isEmpty()) {
                EmptyState(
                    title = "还没有回忆",
                    subtitle = "等我们一起走过一些日子，${assistantName}会把经历整理在这里。" +
                        "这里不是消息列表，是${assistantName}真正记住的部分。",
                    avatarId = state.personaAvatarId,
                    customAvatarPath = state.personaAvatarPath,
                )
            } else {
                BalancedColumns(
                    count = state.recollections.size,
                    verticalGap = 14.dp,
                ) { index ->
                    RecollectionCard(
                        item = state.recollections[index],
                        maxLines = WIDE_CARD_MAX_LINES,
                        maxHighlights = WIDE_CARD_MAX_HIGHLIGHTS,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = MemiDimens.ScreenGutter, end = MemiDimens.ScreenGutter, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "experience-head") {
            ExperienceHead(state = state, onGenerateRecollection = onGenerateRecollection)
        }

        if (state.recollections.isEmpty()) {
            item(key = "experience-empty") {
                EmptyState(
                    title = "还没有回忆",
                    subtitle = "等我们一起走过一些日子，${assistantName}会把经历整理在这里。" +
                        "这里不是消息列表，是${assistantName}真正记住的部分。",
                    avatarId = state.personaAvatarId,
                    customAvatarPath = state.personaAvatarPath,
                )
            }
        } else {
            items(state.recollections, key = { it.id }) { item ->
                RecollectionCard(item)
            }
        }
    }
}

@Composable
private fun ExperienceHead(
    state: MemoryUiState,
    onGenerateRecollection: () -> Unit,
) {
    val assistantName = LocalAssistantName.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "${assistantName}把一起走过的日子重新读过，留下的不是聊天记录。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onGenerateRecollection, enabled = !state.isRecalling) {
            if (state.isRecalling) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text("整理中")
            } else {
                Text("整理最近")
            }
        }
    }
}

@Composable
private fun RecollectionCard(
    item: Recollection,
    /** 同 [MemoryCard]：双栏时收口，让两栏卡片高度可比。单栏不限。 */
    maxLines: Int = Int.MAX_VALUE,
    /** 亮点条数上限。回忆卡高低差主要来自这里，宽屏只留最要紧的几条。 */
    maxHighlights: Int = Int.MAX_VALUE,
) {
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagPill(
                text = periodLabel(item.periodStart, item.periodEnd),
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "${item.messageCount} 段对话",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.summary,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.highlights.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            item.highlights.take(maxHighlights).forEach { highlight ->
                Row(
                    modifier = Modifier.padding(bottom = 7.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 7.dp)
                            .size(5.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), CircleShape),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = highlight,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "整理于 ${formatDay(item.createdAt)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

/* ------------------------------ 记得的事 ------------------------------ */

@Composable
private fun DetailPane(
    state: MemoryUiState,
    wide: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectLayer: (MemoryLayer?) -> Unit,
    onConsolidate: () -> Unit,
    onRequestDelete: (MemoryItem) -> Unit,
    onRequestEdit: (MemoryItem) -> Unit,
) {
    if (wide) {
        // 宽屏：上面是检索条件，下面两栏等高瀑布流，扫读效率比一条长列表高。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = MemiDimens.ScreenGutter,
                    end = MemiDimens.ScreenGutter,
                    top = 12.dp,
                    bottom = 28.dp,
                ),
        ) {
            MemoryStatsCard(state = state, onConsolidate = onConsolidate)
            Spacer(Modifier.height(12.dp))
            MemorySearchField(state = state, onQueryChange = onQueryChange)
            Spacer(Modifier.height(12.dp))
            FlowRowCompat(state = state, onSelectLayer = onSelectLayer)
            Spacer(Modifier.height(16.dp))
            if (state.filtered.isEmpty()) {
                MemoryEmptyResults(state = state)
            } else {
                BalancedColumns(count = state.filtered.size) { index ->
                    val item = state.filtered[index]
                    MemoryCard(
                        item = item,
                        onDelete = { onRequestDelete(item) },
                        onEdit = { onRequestEdit(item) },
                        maxLines = WIDE_CARD_MAX_LINES,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = MemiDimens.ScreenGutter, end = MemiDimens.ScreenGutter, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "stats") {
            MemoryStatsCard(state = state, onConsolidate = onConsolidate)
        }
        item(key = "search") {
            MemorySearchField(state = state, onQueryChange = onQueryChange)
        }
        item(key = "filters") {
            FlowRowCompat(state = state, onSelectLayer = onSelectLayer)
        }

        if (state.filtered.isEmpty()) {
            item(key = "empty") {
                MemoryEmptyResults(state = state)
            }
        } else {
            items(state.filtered, key = { it.id }) { item ->
                MemoryCard(
                    item = item,
                    onDelete = { onRequestDelete(item) },
                    onEdit = { onRequestEdit(item) },
                )
            }
        }
    }
}

@Composable
private fun MemorySearchField(state: MemoryUiState, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = state.query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("搜索内容或关键词") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
    )
}

@Composable
private fun MemoryEmptyResults(state: MemoryUiState) {
    val assistantName = LocalAssistantName.current
    EmptyState(
        title = if (state.memories.isEmpty()) "还没有记忆" else "没有找到相关记忆",
        subtitle = if (state.memories.isEmpty()) {
            "你们聊过的事，${assistantName}会自己慢慢收好。等下次${assistantName}忽然提起，就是记住了。"
        } else {
            "换个关键词，或者切换上面的分类看看。"
        },
        avatarId = state.personaAvatarId,
        customAvatarPath = state.personaAvatarPath,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowCompat(state: MemoryUiState, onSelectLayer: (MemoryLayer?) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LayerFilterChip(
            label = "全部 ${state.memories.size}",
            selected = state.selectedLayer == null,
            onClick = { onSelectLayer(null) },
        )
        val layers = listOf(
            MemoryLayer.SHORT_TERM,
            MemoryLayer.SEMANTIC,
            MemoryLayer.EPISODIC,
            MemoryLayer.RELATIONSHIP,
        )
        layers.forEach { layer ->
            val count = state.memories.count { it.layer == layer }
            LayerFilterChip(
                label = "${layer.label} $count",
                selected = state.selectedLayer == layer,
                onClick = { onSelectLayer(layer) },
            )
        }
    }
}

/* ------------------------------ 通用 ------------------------------ */

@Composable
private fun MemoryStatsCard(state: MemoryUiState, onConsolidate: () -> Unit) {
    val assistantName = LocalAssistantName.current
    MemiCard {
        Text(
            text = "${assistantName}记得 ${state.memories.size} 件关于你的事",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = memorySummaryLine(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        MemiPrimaryButton(
            text = if (state.isConsolidating) "${assistantName}在想…" else "让${assistantName}再想想",
            onClick = onConsolidate,
            enabled = !state.isConsolidating,
            loading = state.isConsolidating,
        )
    }
}

/**
 * 用一句话说清"她现在记住的是什么"，而不是把存储分层和检索方式摊给用户看。
 *
 * 以前这里写的是「摘要 3 · 认知 12 · 事件 5」再挂一个「向量 + 词法混合召回 · 384 维」，
 * 那是给开发看的。用户关心的是她到底记不记得住人。
 */
@Composable
private fun memorySummaryLine(state: MemoryUiState): String {
    val assistantName = LocalAssistantName.current
    val parts = buildList {
        if (state.semanticCount > 0) add("${state.semanticCount} 件是你长期的偏好和样子")
        if (state.eventCount > 0) add("${state.eventCount} 件是你们一起经历的")
        if (state.summaryCount > 0) add("还有一段是最近的你")
    }
    return if (parts.isEmpty()) {
        "再多聊几句，${assistantName}就能慢慢摸清你的脾气。"
    } else {
        "其中" + parts.joinToString("，") + "。"
    }
}

@Composable
private fun MemoryCard(
    item: MemoryItem,
    onDelete: () -> Unit,
    /** 记忆是她的认知，但用户永远有权纠正它。 */
    onEdit: () -> Unit = {},
    /**
     * 双栏时收口到固定行数。
     *
     * 瀑布流的残余落差下限就是"最矮一栏 + 一张卡"，卡片内容长短悬殊的话，
     * 无论怎么分配两栏底部都对不齐。单栏不限，宽屏才收。
     */
    maxLines: Int = Int.MAX_VALUE,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)),
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MemoryLayerBadge(item.layer)
                if (item.status == MemoryStatus.FADED) {
                    Spacer(Modifier.width(8.dp))
                    // 她确实在忘。说出来比假装记得更诚实，也让「记忆会变」这件事看得见。
                    TagPill(
                        text = "有点记不清了",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip),
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.category != MemoryCategory.SUMMARY && item.category.label() != item.layer.label) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.category.label(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = "改一下这条记忆",
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "删除记忆",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.userFacingContent(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatRelative(item.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                )
                Spacer(Modifier.weight(1f))
                // 不显示「重要度 55」这种分数：用户不需要知道内部权重。
                // 「提过几次」「想起几次」才是人话，也正好说明她记牢了没有。
                Text(
                    text = recallFootprint(item),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

/** 这件事在她心里留了多深的印子。只写次数，不写分数。 */
private fun recallFootprint(item: MemoryItem): String {
    val parts = buildList {
        if (item.evidenceCount > 1) add("提过 ${item.evidenceCount} 次")
        if (item.accessCount > 0) add("想起 ${item.accessCount} 次")
    }
    return parts.joinToString(" · ")
}

@Composable
private fun LayerFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun Banner(text: String, container: Color, content: Color) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = container,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun IntentionKind.label(): String = when (this) {
    IntentionKind.EXPLICIT -> "你说过"
    IntentionKind.PREFERENCE -> "偏好"
    IntentionKind.ROUTINE -> "习惯"
}

private fun IntentionProfile.confidenceLabel(): String = when {
    status == IntentionStatus.STALE -> "最近没再提起"
    confidence >= 0.75f -> "比较确定"
    confidence >= 0.55f -> "有些把握"
    else -> "还在留意"
}

private fun GoalSource.label(): String = when (this) {
    GoalSource.PROMISE -> "答应的事"
    GoalSource.SELF -> "自己的目标"
}

private fun Goal.dueLabel(): String {
    val due = dueAt ?: return "没定时间"
    val text = "${formatDay(due)} ${formatClock(due)}"
    return if (due < System.currentTimeMillis()) "已过 $text" else "截止 $text"
}

private fun periodLabel(start: Long, end: Long): String {
    val startLabel = formatDay(start)
    val endLabel = formatDay(end)
    return if (startLabel == endLabel) endLabel else "$startLabel — $endLabel"
}

private fun MemoryCategory.label(): String = when (this) {
    MemoryCategory.PREFERENCE -> "偏好"
    MemoryCategory.FACT -> "事实"
    MemoryCategory.EVENT -> "事件"
    MemoryCategory.PROMISE -> "约定"
    MemoryCategory.EMOTION -> "情绪"
    MemoryCategory.SUMMARY -> "摘要"
    MemoryCategory.OTHER -> "其他"
}
