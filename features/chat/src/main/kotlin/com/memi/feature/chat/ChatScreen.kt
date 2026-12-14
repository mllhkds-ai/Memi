package com.memi.feature.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.CalendarContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.agent.AgentPhase
import com.memi.domain.model.ActionCardBoard
import com.memi.domain.model.ActionCardKind
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.expiredIfDue
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.Stickers
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Mood
import com.memi.ui.components.BannerSlot
import com.memi.ui.components.MemiAvatar
import com.memi.ui.components.MemiHeader
import com.memi.ui.components.PhaseIndicator
import com.memi.ui.components.TagPill
import com.memi.ui.motion.MemiMotion
import com.memi.ui.motion.pressScale
import com.memi.ui.motion.rememberLastNonNull
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import com.memi.ui.util.daysTogether
import com.memi.ui.util.formatClock
import com.memi.ui.util.formatDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File
import kotlin.math.roundToInt

@Composable
fun ChatRoute(
    onOpenDrawer: (() -> Unit)?,
    railVisible: Boolean,
    onOpenSettings: () -> Unit,
    viewModel: ChatViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var hasRecordPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val recordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRecordPermission = granted
        if (!granted) viewModel.showNotice("没有录音权限，去系统设置里允许后再试")
    }
    val handleVoiceStart = {
        if (hasRecordPermission) {
            viewModel.startVoicePress()
        } else {
            recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    // 系统相册选择器（Photo Picker）：不申请读相册权限，用户选哪张才给哪张。
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        // 选完只是挂上去，配文打完再一起发。
        if (uri != null) viewModel.attachImage(uri)
    }
    ChatScreen(
        state = state,
        onInputChange = viewModel::onInputChange,
        onClearInput = viewModel::clearInput,
        onToggleInputMode = viewModel::toggleInputMode,
        onSwitchToTextAndFocus = viewModel::switchToTextAndFocus,
        onDismissInputHint = viewModel::dismissInputHint,
        onSend = viewModel::send,
        onPickImage = {
            imagePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onRemoveImage = viewModel::removePendingImage,
        onImageBlocked = viewModel::notifyVisionBlocked,
        onOpenDrawer = onOpenDrawer,
        railVisible = railVisible,
        onDismissError = viewModel::dismissError,
        onDismissNotice = viewModel::dismissNotice,
        onOpenSettings = onOpenSettings,
        onCardAction = { messageId, action ->
            if (action == CardAction.VIEW_CALENDAR) {
                openCalendar(context)
            } else {
                viewModel.onCardAction(messageId, action)
            }
        },
        onRefreshCards = viewModel::refreshCards,
        onDismissFocusedCard = viewModel::dismissFocusedCard,
        onVoicePressStart = handleVoiceStart,
        onVoicePressFinish = viewModel::finishVoicePress,
        onVoicePressCancel = viewModel::cancelRecording,
        onSpeak = viewModel::speak,
        onDismissProactive = viewModel::dismissProactiveById,
        onActOnProactive = viewModel::actOnProactiveById,
        onCompleteGoal = viewModel::completeProactiveGoalById,
    )
}

/** 打开系统日历的「今天」视图；eventId 没有通用深链，只能落到当前时间。 */
private fun openCalendar(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        data = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
    }
    runCatching { context.startActivity(intent) }
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onClearInput: () -> Unit,
    onToggleInputMode: () -> Unit,
    onSwitchToTextAndFocus: () -> Unit,
    onDismissInputHint: () -> Unit,
    onSend: (String) -> Unit,
    onPickImage: () -> Unit,
    onRemoveImage: () -> Unit,
    onImageBlocked: () -> Unit,
    onOpenDrawer: (() -> Unit)?,
    railVisible: Boolean,
    onDismissError: () -> Unit,
    onDismissNotice: () -> Unit,
    onOpenSettings: () -> Unit,
    onCardAction: (messageId: String, action: CardAction) -> Unit,
    /** 打开「事件」前先对一次账：过期的待确认卡要当场改成过期，不然它会一直挂着按钮。 */
    onRefreshCards: () -> Unit,
    /** 收起浮窗里的卡片；卡本身还在「事件」箱里。 */
    onDismissFocusedCard: () -> Unit,
    onVoicePressStart: () -> Unit,
    onVoicePressFinish: (VoiceReleaseAction) -> Unit,
    onVoicePressCancel: () -> Unit,
    onSpeak: (com.memi.domain.model.ChatMessage) -> Unit,
    onDismissProactive: (String) -> Unit,
    onActOnProactive: (String) -> Unit,
    onCompleteGoal: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    var didInitialScroll by remember { mutableStateOf(false) }
    // 点开的图片；非空时全屏看，点一下关掉。
    var viewer by remember { mutableStateOf<ViewerTarget?>(null) }
    // 「事件」浮层：聊天里的回执卡按"要不要你动手"重排一遍。
    var cardsVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        ChatUiBus.openCards.collect { open ->
            if (open) {
                cardsVisible = true
                ChatUiBus.consumeOpenCards()
            }
        }
    }
    // 「事件」入口在屏幕上的位置：卡片归档时朝它飞过去，动画才有落点。
    var cardsEntryCenter by remember { mutableStateOf<Offset?>(null) }
    // 每归档一张卡 +1，用来让入口图标弹一下——"收到了"要看得见。
    var cardsFiledTick by remember { mutableStateOf(0) }
    /*
     * 卡片不再进对话流：它由浮窗承接，处理完落进「事件」箱。
     * 这里过滤的是"怎么显示"，state.messages 仍然保留全部消息——
     * 事件页、回执卡状态、说话人分组都还要用它们。
     */
    val visibleMessages = remember(state.messages) {
        state.messages.filter { MessageProjection.actionCard(it) == null }
    }
    /*
     * 缩略图"此刻"在窗口里的位置，按图片路径记。
     *
     * 不能只在点开那一刻记一次：对话框会抢焦点，输入法跟着收起，聊天区视口
     * 高度一变列表就会滚——图还开着，缩略图已经不在原地了。收回时若还落到
     * 旧位置，最后那一下就会"跳"到真正的缩略图上。所以这里持续更新，
     * 收回动画跟着最新值走。
     */
    val imageBounds = remember { mutableStateMapOf<String, Rect>() }
    // 已经弹过一次的贴纸。列表项被回收重建时不能再弹一遍，否则翻历史时满屏贴纸一起跳。
    val seenStickerIds = remember { mutableSetOf<String>() }
    val latestState by rememberUpdatedState(state)
    // 最近一次"跟着滚过"的自己那条消息。用来区分"我发的"和"她回的"。
    var lastFollowedUserId by remember { mutableStateOf<String?>(null) }

    /*
     * 只在列表项数量变化时决定要不要跟到底——新消息、新气泡、思考中占位都算。
     * 不监听滚动位置：那会让用户轻轻上滑一下就被拽回底部。
     */
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { count ->
                if (count <= 0) return@collect
                val target = count - 1
                val ownUser = latestState.messages.lastOrNull { it.role == MessageRole.USER }?.id
                val ownArrived = ownUser != null && ownUser != lastFollowedUserId
                when {
                    // 首次载入很长的时间线时直接落到底，避免"一路滚下去"的观感；
                    // 自己刚发出去的那条也直接跳——正翻着历史时更应该立刻回到对话里。
                    !didInitialScroll || ownArrived -> {
                        listState.scrollToItem(target)
                        didInitialScroll = true
                        lastFollowedUserId = ownUser
                    }
                    // 其它情况（她的回复、思考中）只在本来就贴着底时才跟随。
                    // 她正在回复时必须用即时滚动：这一轮里每个字都会触发一次跟随，
                    // 动画滚动会被下一次跟随打断，滚到一半又弹回去，看起来就是上下跳。
                    listState.isPinnedToBottom() -> {
                        if (latestState.isResponding) {
                            listState.scrollToItem(target)
                        } else {
                            listState.animateScrollToItem(target)
                        }
                    }
                }
            }
    }
    /*
     * 流式跟随。
     *
     * 这里用 requestScrollToItem 而不是 scrollToItem，原因不在"快慢"，在"抢锁与取消"：
     * scrollToItem 是挂起的，内部要拿滚动互斥锁并同步强制重测；而每来一个字都会让
     * 上面这个 LaunchedEffect 重启一次——也就是每来一个字就取消上一个还卡在锁里的协程。
     * 取消发生在 scroll 块内部时，位置可能已经改了、重测却没走完，
     * 下一个字再来纠正一次，视觉上就是列表一上一下地弹。
     *
     * requestScrollToItem 不挂起、不抢锁，只把"滚到第几项"挂到下一次测量上：
     * 同一帧内来多少字都合并成一次，并且和"文字变长"那趟测量落在同一趟里。
     * 索引越界也不用担心——测量里会把 firstVisibleItemIndex 钳到 itemsCount - 1。
     */
    LaunchedEffect(state.streamingText.length, state.streamingBubbles.size) {
        val hasStreaming = state.streamingText.isNotEmpty() || state.streamingBubbles.isNotEmpty()
        val count = listState.layoutInfo.totalItemsCount
        if (hasStreaming && count > 0 && listState.isPinnedToBottom()) {
            listState.requestScrollToItem(count - 1)
        }
    }
    /*
     * 键盘弹出时视口会变矮，但列表项数量一条都没变——上面那个监听收不到通知，
     * 于是停在原来的位置，最后几条就被输入法压住了。
     *
     * 这里必须"逐帧跟"，不能等输入法动画结束再跟。
     * 之前为了压抖动在这里加了 90ms 防抖，结果适得其反：视口高度在动画期间每帧都在变，
     * 每次变化都在取消上一次等待，于是整个动画期间一次都不滚；动画结束高度不再变，
     * 才等到 90ms 后滚一下——看起来就是"键盘展开完了，内容才往上跳"，完全脱节。
     *
     * 现在每个视口变化都跟一次，并且用 requestScrollToItem：
     * 它不挂起、不抢滚动锁，只把目标位置挂到下一次测量，和视口变化落在同一帧里，
     * 所以列表是跟着键盘一起往上走的。内容比视口矮时最大滚动量为 0，请求会被钳住，不会乱动。
     */
    LaunchedEffect(listState) {
        var wasPinned = true
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collect { height ->
                if (height <= 0) return@collect
                val count = listState.layoutInfo.totalItemsCount
                // 已经到底就不用请求，省掉一次没有意义的滚动请求；
                // 内容比视口矮时 canScrollForward 是 false，也不会白滚。
                if (count > 0 &&
                    listState.canScrollForward &&
                    (wasPinned || listState.isPinnedToBottom())
                ) {
                    listState.requestScrollToItem(count - 1)
                }
                wasPinned = listState.isPinnedToBottom()
            }
    }
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(3200)
            onDismissNotice()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        /*
         * 空状态的"紧凑度"：0 = 舒展，1 = 紧凑。按可用高度线性插值，不再是布尔档位。
         *
         * 之前用的是"高度跌破 520dp 就换紧凑版"，问题不在换版本身，在"什么时候才跨过"：
         * 键盘要升到八成多，可用高度才压到阈值以下，换版（哪怕做了 200ms 过渡）
         * 也是在键盘动画结束之后才跑——看起来就是"键盘展开完了，内容才开始往上动"。
         * 阈值 + 过渡只能让换版变柔和，改不掉它迟到。
         *
         * 改成插值之后，紧凑度是可用高度的连续函数：键盘每帧上移多少，内容就收多少，
         * 两者天然是同一个进度，不存在"等键盘停了再动"。
         *
         * 区间取 200dp（680→480）：手机竖屏键盘大约 300dp，正好把整段收缩摊到整段动画上，
         * 不会在某一帧里一次性收完。横屏本来就矮，直接落在 1，和原来一致。
         */
        val compactness = ((680.dp - maxHeight) / 200.dp).coerceIn(0f, 1f)
        val wideLayout = maxWidth > 600.dp
        // 气泡不再写死 312dp：宽屏上跟着宽度走，手机上仍然贴边。
        val bubbleMaxWidth = (maxWidth * 0.62f)
            .coerceAtMost(MemiDimens.BubbleMaxWidth)
            .coerceAtLeast(240.dp)
        val overlayGeometry = remember { VoiceOverlayGeometry() }
        var voiceDragZone by remember { mutableStateOf(VoiceReleaseAction.SEND) }
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
        ChatHeader(
            state = state,
            onOpenDrawer = onOpenDrawer,
            railVisible = railVisible,
            onOpenCards = {
                // 先对账再打开：24 小时没人理的待确认卡应当当场变成「过期」，
                // 而不是继续挂着一个点了会失败的按钮。
                onRefreshCards()
                cardsVisible = true
            },
            onEntryBounds = { cardsEntryCenter = it },
            filedTick = cardsFiledTick,
        )

        BannerSlot(visible = !state.hasApiKey) {
            InfoBanner(
                // 现在是硬门槛：没有模型就没有对话，不再假装"本地也能聊"。
                text = "还没有接入模型 · 接入后${state.personaName}才能开口",
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = MemiTint.Container),
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                showArrow = true,
                onClick = onOpenSettings,
            )
        }
        /*
         * 三条横幅都用"记住最后一次非空值 + 展开/收起"：
         * 状态被清空的那一刻内容还在，退出动画才有东西可收，而不是先变空白再收高度。
         */
        val notice = rememberLastNonNull(state.notice)
        val error = rememberLastNonNull(state.error)
        val suggestion = rememberLastNonNull(state.proactiveSuggestion)

        BannerSlot(visible = state.notice != null) {
            if (notice != null) {
                InfoBanner(
                    text = notice,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = onDismissNotice,
                )
            }
        }
        BannerSlot(visible = state.error != null) {
            if (error != null) {
                InfoBanner(
                    text = error,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    showClose = true,
                    onClick = onDismissError,
                )
            }
        }
        BannerSlot(visible = state.proactiveSuggestion != null) {
            if (suggestion != null) {
                ProactiveCard(
                    title = suggestion.title,
                    body = suggestion.body,
                    actLabel = if (suggestion.kind == com.memi.domain.model.ProactiveKind.PROMISE_DUE) "做完了" else "聊一聊",
                    onAct = {
                        if (suggestion.kind == com.memi.domain.model.ProactiveKind.PROMISE_DUE) {
                            onCompleteGoal(suggestion.id)
                        } else {
                            onActOnProactive(suggestion.id)
                        }
                    },
                    onDismiss = { onDismissProactive(suggestion.id) },
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = MemiDimens.ScreenGutter,
                vertical = 12.dp,
            ),
            // 组内间距由这里给（6dp），跨组再由 item 自己加 8dp：
            // 连发的几条贴在一起，一问一答之间才有一口气。
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (visibleMessages.isEmpty() && !state.isResponding) {
                item(key = "empty") {
                    Box(modifier = Modifier.fillMaxWidth().itemShift(this)) {
                        /*
                         * 空状态直接吃"紧凑度"，不再做档位切换。
                         *
                         * 头像、间距、标题字号都按 compactness 连续插值：键盘升到哪儿，
                         * 内容就收到哪儿，视觉上是一起往上走的，而不是"键盘停了再跳一下"。
                         * 上一版包在这里的 AnimatedContent 已经去掉——它是"换完之后再过渡"，
                         * 天然比键盘晚一步，压不平那个错位。
                         *
                         * 代价：键盘动画期间（约 200ms）这个子树每帧重组一次。
                         * 它只有头像 + 两行字 + 三张卡片，而且只在空对话时存在，可以接受。
                         */
                        if (state.hasApiKey) {
                            EmptyChat(
                                state = state,
                                onSend = onSend,
                                compactness = compactness,
                                wide = wideLayout,
                            )
                        } else {
                            SetupChat(
                                state = state,
                                compactness = compactness,
                                onOpenSettings = onOpenSettings,
                            )
                        }
                    }
                }
            }

            itemsIndexed(visibleMessages, key = { _, message -> message.id }) { index, message ->
                val previous = visibleMessages.getOrNull(index - 1)
                val next = visibleMessages.getOrNull(index + 1)
                val newDay = previous == null ||
                    formatDay(previous.createdAt) != formatDay(message.createdAt)
                /*
                 * 连发的几条算一组：组内只画一次头像、时间只标在最后一条，
                 * 组与组之间多留一口气。原来每条都带头像和时间，
                 * 一轮连发三条看上去像三条互不相干的回复。
                 */
                val grouped = previous != null &&
                    previous.turnId == message.turnId &&
                    previous.role == message.role
                val lastOfGroup = next == null ||
                    next.turnId != message.turnId ||
                    next.role != message.role
                // 贴纸只在第一次出现时弹一下：列表项滚出视口会被回收重建，
                // 每次重建都重放一遍的话，翻历史时满屏贴纸会一起跳。
                val animateSticker = remember(message.id) {
                    index >= visibleMessages.lastIndex - 2 && seenStickerIds.add(message.id)
                }
                /*
                 * 一条消息可能由"日期胶囊 + 气泡"两块组成，先包成一层再挂 animateItem，
                 * 否则同一个 item 里两个节点各自持有动画状态，位移会互相打架。
                 *
                 * 新消息淡入 + 其余条目位移过渡，解决两个观感问题：
                 * 1. 消息从"凭空出现"变成"落进来"；
                 * 2. 思考气泡收起、真消息落库时，列表不再整体跳一下。
                 */
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .itemShift(this)
                        // 组内贴着走，跨组多留一口气：节奏感全靠这个差值。
                        .padding(top = if (grouped && !newDay) 0.dp else 8.dp),
                ) {
                    if (newDay) {
                        val dayIndex = state.firstChatAt
                            ?.let { daysTogether(it, message.createdAt) }
                            ?: 0
                        DayChip(
                            text = if (dayIndex > 0) {
                                "第 $dayIndex 天 · ${formatDay(message.createdAt)}"
                            } else {
                                formatDay(message.createdAt)
                            },
                        )
                    }
                    // 卡片不会再走到这里：它们在 visibleMessages 里已经被过滤掉了。
                    MessageBubble(
                        message = message,
                        mood = state.mood,
                        avatarId = state.personaAvatarId,
                        avatarPath = state.personaAvatarPath,
                        recallCount = if (message.id == state.lastAssistantId) state.recalledCount else 0,
                        skillName = if (message.id == state.lastAssistantId) state.lastSkillName else null,
                        isSpeaking = state.speakingMessageId == message.id,
                        maxWidth = bubbleMaxWidth,
                        onSpeak = { onSpeak(message) },
                        onImageClick = { path, bounds -> viewer = ViewerTarget(path, bounds) },
                        onImageBounds = { path, bounds -> imageBounds[path] = bounds },
                        showAvatar = lastOfGroup,
                        showMeta = lastOfGroup,
                        animateSticker = animateSticker,
                    )
                }
            }

            if (state.isResponding) {
                item(key = "thinking") {
                    Box(modifier = Modifier.fillMaxWidth().itemShift(this)) {
                        ThinkingBubble(
                            phase = state.phase,
                            settledBubbles = state.streamingBubbles.map { it.text },
                            streamingText = state.streamingText,
                            recalledCount = state.recalledCount,
                            skillName = state.activeSkillName,
                            mood = state.mood,
                            avatarId = state.personaAvatarId,
                            avatarPath = state.personaAvatarPath,
                            maxWidth = bubbleMaxWidth,
                        )
                    }
                }
            }

            item(key = "footer") { Spacer(Modifier.height(4.dp)) }
        }

        /*
         * 卡片浮层放在列表和输入框之间，是**参与布局**的：
         * 它一出现，列表视口就变矮——现有的"视口变化就重新贴底"逻辑会顺势把最新一条消息
         * 顶到卡片上方，不用再为遮挡做额外处理。若改成叠在列表上，刚生成的回复会被卡片压住，
         * 而那正是用户刚等到的内容。
         *
         * 归档动画用 graphicsLayer 平移，不影响布局，所以飞出去的过程不会让列表抖动。
         */
        val focusedMessage = state.focusedCardId
            ?.let { id -> state.messages.firstOrNull { it.id == id } }
        val focusedPayload = focusedMessage?.let { MessageProjection.actionCard(it) }
        if (focusedMessage != null && focusedPayload != null) {
            FloatingActionCard(
                payload = focusedPayload.expiredIfDue(System.currentTimeMillis()),
                enabled = !state.isConfirmingCalendar,
                target = cardsEntryCenter,
                modifier = Modifier.padding(horizontal = MemiDimens.ScreenGutter, vertical = 8.dp),
                onAction = { action -> onCardAction(focusedMessage.id, action) },
                onFiled = {
                    onDismissFocusedCard()
                    cardsFiledTick++
                },
            )
        }

        ChatInputBar(
            input = state.input,
            inputMode = state.inputMode,
            /*
             * 回复过程中不锁输入框：再发一条就是打断上一轮，比"等她说完"自然。
             * 待确认的日历草稿也不再锁——卡片已经浮在眼前，就算被关掉也还在「事件」箱里，
             * 没道理为了一张卡不让用户说话。
             */
            enabled = state.hasApiKey,
            placeholder = when {
                !state.hasApiKey -> "接入模型后才能聊天…"
                state.isImportingImage -> "正在读这张图…"
                state.pendingImage != null -> "给这张图配一句话…（也可以直接发）"
                !state.isResponding -> "和${state.personaName}说点什么…"
                else -> "${state.personaName}还在说…发一条可以打断"
            },
            onInputChange = onInputChange,
            onClearInput = onClearInput,
            onToggleInputMode = onToggleInputMode,
            onSwitchToTextAndFocus = onSwitchToTextAndFocus,
            focusInputTick = state.focusInputTick,
            onSend = { onSend(state.input) },
            pendingImage = state.pendingImage,
            onRemoveImage = onRemoveImage,
            isRecording = state.isRecording,
            isTranscribing = state.isTranscribing,
            isTranscribingToInput = state.isTranscribingToInput,
            dragZone = voiceDragZone,
            voiceEnabled = state.hasApiKey,
            overlayGeometry = overlayGeometry,
            onVoicePressStart = {
                voiceDragZone = VoiceReleaseAction.SEND
                onVoicePressStart()
            },
            onVoiceDragZoneChange = { voiceDragZone = it },
            onVoicePressFinish = onVoicePressFinish,
            onVoicePressCancel = onVoicePressCancel,
            imageEnabled = state.hasApiKey,
            imageImporting = state.isImportingImage,
            imageSupported = state.canSendImages,
            // 模型看不了图时不把按钮变灰：点了给一句解释，比一个点不动的图标有用。
            onImageClick = { if (state.canSendImages) onPickImage() else onImageBlocked() },
            inputHint = state.inputHint,
            onDismissInputHint = onDismissInputHint,
        )
        }

        VoiceRecordingOverlay(
            isRecording = state.isRecording,
            amplitude = state.voiceAmplitude,
            dragZone = voiceDragZone,
            hasTextDraft = state.input.isNotBlank(),
            hasPendingImage = state.pendingImage != null,
            geometry = overlayGeometry,
        )
    }

    viewer?.let { target ->
        ImageViewer(
            path = target.path,
            // 用最新位置；图片被回收掉（列表滚远了）才退回点开时记的那个。
            origin = imageBounds[target.path] ?: target.origin,
            onDismiss = { viewer = null },
        )
    }

    if (cardsVisible) {
        CardsSheet(
            messages = state.messages,
            suggestions = state.proactiveSuggestions,
            onDismiss = { cardsVisible = false },
            onAction = onCardAction,
            onActSuggestion = onActOnProactive,
            onDismissSuggestion = onDismissProactive,
            onCompleteSuggestion = onCompleteGoal,
            busy = state.isConfirmingCalendar,
        )
    }
}

@Composable
private fun ChatHeader(
    state: ChatUiState,
    onOpenDrawer: (() -> Unit)?,
    railVisible: Boolean,
    onOpenCards: () -> Unit,
    onEntryBounds: (Offset) -> Unit,
    filedTick: Int,
) {
    val days = state.firstChatAt?.let { daysTogether(it) } ?: 0
    // 只在消息列表/建议变化时数一遍，打字时不做无意义的全表扫描。
    // 主动建议也算"等你动手"，和事件页的头部计数保持同一口径。
    val pendingCards = remember(state.messages, state.proactiveSuggestions) {
        ActionCardBoard.pendingCount(state.messages, System.currentTimeMillis()) +
            state.proactiveSuggestions.size
    }
    // 和另外三个页面共用同一个页头：菜单键大小、上边距、标题字号都从这里来，
    // 切页面时图标和标题不会再跳一下。
    MemiHeader(
        title = state.personaName,
        subtitle = if (railVisible) {
            state.mood.label()
        } else {
            buildString {
                if (days > 0) append("相伴第 $days 天")
                if (days > 0) append(" · ")
                append(state.mood.label())
            }
        },
        onOpenDrawer = onOpenDrawer,
        // 宽屏时她的头像和"第几天"都在左侧常驻栏里，这里不再重复第二颗。
        leading = if (railVisible) {
            null
        } else {
            {
                MemiAvatar(
                    size = 46.dp,
                    mood = state.mood,
                    avatarId = state.personaAvatarId,
                    customAvatarPath = state.personaAvatarPath,
                )
            }
        },
        titleTrailing = {
            Spacer(Modifier.width(8.dp))
            TagPill(text = state.growthStage.label)
        },
        trailing = {
            CardsEntryButton(
                pending = pendingCards,
                onClick = onOpenCards,
                onBounds = onEntryBounds,
                pulse = filedTick,
            )
        },
    )
}

/**
 * 「事件」入口。
 *
 * 只给待确认的数量加角标：其它状态不需要用户动手，标个数字反而像在催。
 */
@Composable
private fun CardsEntryButton(
    pending: Int,
    onClick: () -> Unit,
    onBounds: (Offset) -> Unit,
    /** 每归档一张卡 +1。 */
    pulse: Int,
) {
    val bump = remember { Animatable(1f) }
    LaunchedEffect(pulse) {
        if (pulse > 0) {
            bump.snapTo(1.45f)
            bump.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
    }
    Box(
        modifier = Modifier.onGloballyPositioned { onBounds(it.boundsInRoot().center) },
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Rounded.FilterNone,
                contentDescription = "事件",
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer {
                        scaleX = bump.value
                        scaleY = bump.value
                    },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pending > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp)
                    .size(15.dp)
                    .graphicsLayer {
                        scaleX = bump.value
                        scaleY = bump.value
                    }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (pending > 9) "9+" else pending.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun InfoBanner(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    showArrow: Boolean = false,
    showClose: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (showClose) Icons.Rounded.Close else Icons.Rounded.Info,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = contentColor.copy(alpha = 0.8f),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            if (showArrow) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = contentColor.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun ProactiveCard(
    title: String,
    body: String,
    actLabel: String = "聊一聊",
    onAct: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("知道了")
                }
                Spacer(Modifier.width(4.dp))
                Button(onClick = onAct) {
                    Text(actLabel)
                }
            }
        }
    }
}

/**
 * 按比例在"舒展"和"紧凑"两档之间取值。
 *
 * 不直接用 if 判断，是因为 if 只能给出两个结果，两个结果之间必然有一个跳变点；
 * 而键盘是连续升起来的，内容也应该连续收下去。插值没有那个点。
 */
private fun lerpDp(roomy: Dp, tight: Dp, fraction: Float): Dp =
    (roomy.value + (tight.value - roomy.value) * fraction).dp

/**
 * 标题字号在 headlineMedium 和 titleLarge 之间连续插值。
 *
 * 两档差 6sp，直接换档会在换的那一刻"啪"一下；字号和行高一起插值，
 * 整个收缩过程中字是缓慢变小变紧的，看不出换档。
 * 字重、字距两档一致，不用动。
 */
@Composable
private fun lerpTitleStyle(fraction: Float): TextStyle {
    val roomy = MaterialTheme.typography.headlineMedium
    val tight = MaterialTheme.typography.titleLarge
    if (fraction <= 0f) return roomy
    if (fraction >= 1f) return tight
    return roomy.copy(
        fontSize = lerpSp(roomy.fontSize, tight.fontSize, fraction),
        lineHeight = lerpSp(roomy.lineHeight, tight.lineHeight, fraction),
    )
}

private fun lerpSp(roomy: TextUnit, tight: TextUnit, fraction: Float): TextUnit =
    if (roomy.isUnspecified || tight.isUnspecified) {
        roomy
    } else {
        (roomy.value + (tight.value - roomy.value) * fraction).sp
    }

@Composable
private fun EmptyChat(
    state: ChatUiState,
    onSend: (String) -> Unit,
    compactness: Float,
    wide: Boolean,
) {
    // 只有"排布方式"这类跳不了的东西才用离散判断（宽屏横排 vs 竖排）。
    // 尺寸和字号一律走插值，换档不留接缝。
    val compact = compactness > 0.5f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = lerpDp(10.dp, 2.dp, compactness), bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MemiAvatar(
            size = lerpDp(88.dp, 64.dp, compactness),
            mood = state.mood,
            avatarId = state.personaAvatarId,
            customAvatarPath = state.personaAvatarPath,
        )
        Spacer(Modifier.height(lerpDp(12.dp, 6.dp, compactness)))
        Text(
            text = "我是${state.personaName}",
            style = lerpTitleStyle(compactness),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (compact) {
                "你把小事说给我，我会替你记着。"
            } else {
                "你把小事说给我，我会替你记着。今天想从哪一件说起？"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(lerpDp(16.dp, 8.dp, compactness)))
        val suggestions = listOf(
            "你好呀，第一次见面",
            "我叫小林，喜欢不加糖的美式",
            "你还记得我吗？",
        )
        if (compact && wide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { suggestion ->
                    SuggestionCard(
                        text = suggestion,
                        modifier = Modifier.weight(1f),
                        onClick = { onSend(suggestion) },
                    )
                }
            }
        } else {
            suggestions.forEach { suggestion ->
                SuggestionCard(
                    text = suggestion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    onClick = { onSend(suggestion) },
                )
            }
        }
    }
}

/**
 * 没有接入模型时的首屏。
 * 以前这里会摆一段"本地陪伴模式也能聊"的暗示，现在直接说清楚门槛在哪、下一步点哪里。
 */
@Composable
private fun SetupChat(
    state: ChatUiState,
    compactness: Float,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = lerpDp(10.dp, 2.dp, compactness), bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MemiAvatar(
            size = lerpDp(88.dp, 64.dp, compactness),
            mood = state.mood,
            avatarId = state.personaAvatarId,
            customAvatarPath = state.personaAvatarPath,
        )
        Spacer(Modifier.height(lerpDp(14.dp, 8.dp, compactness)))
        Text(
            text = "想聊天，得先给我接上一个模型",
            style = lerpTitleStyle(compactness),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "对话交给线上大模型；记忆、人格和聊天记录仍然只留在本机。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(lerpDp(18.dp, 12.dp, compactness)))
        Button(
            onClick = onOpenSettings,
            modifier = Modifier.height(46.dp),
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
        ) {
            Text("去接入模型", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "支持 DeepSeek、OpenAI、Kimi、智谱、通义、豆包、Gemini 与本地 Ollama",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SuggestionCard(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            // 按下去缩一点，抬起回弹：卡片的点击区域大，没有按压反馈会显得"没点着"。
            .pressScale(interaction, pressedScale = 0.97f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DayChip(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        // 裸文字夹在两段对话之间，容易被当成某条消息的一部分；给它一块很浅的底。
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * 列表项的位移过渡。
 *
 * **只做位置，不做透明度。** 这不是偷懒，是踩过的坑：
 * `animateItem` 的淡入淡出会在三处把同一段内容同时画两遍——
 * 1. 思考气泡落库时，旧气泡的淡出残影叠在新消息上，同一段文字半透明重影；
 * 2. 空状态被移除时，那一大块（头像 + 标题 + 建议卡）的残影盖在新消息上；
 * 3. 列表项滚出视口被回收、再滚回来时淡入会重放，键盘一弹整屏一起闪。
 *
 * 位移没有这些问题：它只改绘制位置，不参与透明度，也不会在回收重建时重放。
 */
private fun Modifier.itemShift(scope: LazyItemScope): Modifier = with(scope) {
    animateItem(
        fadeInSpec = null,
        placementSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            visibilityThreshold = IntOffset(0, 1),
        ),
        fadeOutSpec = null,
    )
}

/**
 * 气泡本体：只管形状和底色，内容交给调用方。
 *
 * 一条消息现在可能拆成两三个气泡（图一条、配文一条），
 * 形状得一致，但里面的东西不一定是"一段字"，所以不在这里定内容。
 *
 * 助手气泡比用户气泡多一根发丝描边：surface(#FFFCF7) 压在 background(#F6F0E6) 上
 * 只差几个明度，没有描边时一长串对话下来边界会糊在米色里，读起来像"字浮在纸上"。
 */
@Composable
private fun BubbleBody(isUser: Boolean, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(
        topStart = if (isUser) 20.dp else 5.dp,
        topEnd = if (isUser) 5.dp else 20.dp,
        bottomEnd = 20.dp,
        bottomStart = 20.dp,
    )
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            )
            .then(
                if (isUser) {
                    Modifier
                } else {
                    Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
                        shape = shape,
                    )
                },
            )
            .padding(horizontal = 15.dp, vertical = 11.dp),
    ) {
        content()
    }
}

/**
 * 一张贴纸。
 *
 * 裸 emoji 浮在对话里像个没加载出来的图，所以给它一块很浅的底和一次弹入：
 * 底要淡到不抢气泡的戏，弹入要短到不拖慢"她回话了"这件事。
 * 表外的 id 直接不画——模型偶尔会编一个不存在的 id，
 * 画不出来就当没发过，不要留个空框让用户以为是图片没加载出来。
 */
@Composable
private fun StickerBlock(stickerId: String, animate: Boolean = true) {
    val sticker = Stickers.byId(stickerId) ?: return
    var appeared by remember(stickerId) { mutableStateOf(!animate) }
    LaunchedEffect(stickerId, animate) { if (animate) appeared = true }
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "stickerPop",
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                val scale = 0.7f + 0.3f * progress
                scaleX = scale
                scaleY = scale
                alpha = progress.coerceIn(0f, 1f)
            }
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = sticker.glyph,
            fontSize = 44.sp,
            lineHeight = 50.sp,
        )
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    mood: Mood,
    avatarId: String,
    avatarPath: String?,
    recallCount: Int,
    skillName: String?,
    isSpeaking: Boolean,
    maxWidth: Dp,
    onSpeak: () -> Unit,
    onImageClick: (String, Rect) -> Unit,
    onImageBounds: (String, Rect) -> Unit,
    /** 这一轮连发的最后一条才画头像：三条气泡配三个一样的头，看着像复读。 */
    showAvatar: Boolean = true,
    /** 时间与朗读入口只在每轮最后一条出现；正在朗读的那条始终显示，否则没法停。 */
    showMeta: Boolean = true,
    /** 贴纸第一次出现时弹一下；翻历史时不该重放。 */
    animateSticker: Boolean = true,
) {
    val isUser = message.role == MessageRole.USER
    val blocks = MessageProjection.blocks(message)
    // 图和配文分开成两块：图自己站一条，字自己一个气泡。
    // 塞进同一个框里会变成"一条长条里装着半张图和半截话"，两样都看不清。
    val images = blocks.filterIsInstance<MessageBlock.Image>()
    // 贴纸和图一样不套气泡底色：它本身就是一张图，再套个框就成了"框里套框"。
    val stickers = blocks.filterIsInstance<MessageBlock.Sticker>()
    val caption = blocks
        .filterIsInstance<MessageBlock.Text>()
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!isUser) {
            // 不画头像时也要占住同样的宽度，否则连发的几条气泡左边会参差。
            if (showAvatar) {
                MemiAvatar(
                    size = 30.dp,
                    mood = mood,
                    avatarId = avatarId,
                    customAvatarPath = avatarPath,
                )
            } else {
                Spacer(Modifier.size(30.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = maxWidth),
        ) {
            if (!isUser && (skillName != null || recallCount > 0)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (skillName != null) {
                        TagPill(
                            text = skillName,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (recallCount > 0) RecallChip(recallCount)
                }
                Spacer(Modifier.height(4.dp))
            }
            images.forEachIndexed { index, image ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                ChatImage(
                    path = image.path,
                    maxWidth = maxWidth,
                    onBounds = { bounds -> onImageBounds(image.path, bounds) },
                    onClick = { bounds -> onImageClick(image.path, bounds) },
                )
            }
            stickers.forEachIndexed { index, sticker ->
                if (index > 0 || images.isNotEmpty()) Spacer(Modifier.height(6.dp))
                StickerBlock(stickerId = sticker.id, animate = animateSticker)
            }
            if (caption.isNotEmpty()) {
                if (images.isNotEmpty() || stickers.isNotEmpty()) Spacer(Modifier.height(6.dp))
                BubbleBody(isUser = isUser) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                        color = if (isUser) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
            if (showMeta || isSpeaking) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showMeta) {
                        Text(
                            text = formatClock(message.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                alpha = MemiTextAlpha.Tertiary,
                            ),
                        )
                    }
                    if (!isUser && MessageProjection.isSpeakable(message)) {
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.size(28.dp),
                        ) {
                            if (isSpeaking) {
                                // 播报中不摆一个"X"：那个符号读起来像删除，不像"正在说"。
                                SpeakingBars(tint = MaterialTheme.colorScheme.primary)
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = "朗读",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 气泡里的图片。
 *
 * 显示比例夹在 [MIN_RATIO]～[MAX_RATIO] 之间并裁切：长截图按原比例会占满整屏，
 * 宽全景又会压成一条缝。看全图点一下就行，缩略图只要"看得出是什么"。
 */
@Composable
private fun ChatImage(
    path: String,
    maxWidth: Dp,
    onBounds: (Rect) -> Unit,
    onClick: (Rect) -> Unit,
) {
    val context = LocalContext.current
    val file = remember(path) { chatImageFile(context.filesDir, path) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file.path, file.length()) {
        value = withContext(Dispatchers.IO) { decodeChatImage(file, THUMBNAIL_PX) }
    }
    val image = bitmap
    if (image == null) {
        // 文件没了（清过数据、换过设备）就摆一个占位，别留一块空白让人以为在加载。
        Box(
            modifier = Modifier
                .size(width = 168.dp, height = 120.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = "图片打不开了",
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val ratio = (image.width.toFloat() / image.height.coerceAtLeast(1))
        .coerceIn(MIN_IMAGE_RATIO, MAX_IMAGE_RATIO)
    // 点开全屏时要知道"从哪儿长出来"，所以记下自己在窗口里的位置。
    // 用 boundsInRoot 而不是 boundsInWindow：列表和全屏都在同一个窗口里，
    // 而对话框那边已经关掉了 decorFitsSystemWindows，坐标空间是同一套。
    // 位置变了就上报一次，全屏那边收回时会跟着最新值走（列表可能已经滚过）。
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Box(
        modifier = Modifier
            // 图不再塞进气泡里，就不用替气泡的内边距让出 8dp，直接顶到气泡宽度的上限。
            .widthIn(max = maxWidth)
            .heightIn(max = 280.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(IMAGE_CORNER))
            .onGloballyPositioned { layout ->
                val next = layout.boundsInRoot()
                if (next != bounds) {
                    bounds = next
                    onBounds(next)
                }
            }
            .pointerInput(path) { detectTapGestures { onClick(bounds) } },
    ) {
        Image(
            bitmap = image,
            contentDescription = "图片",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 点开全屏时的起点：看的是哪张图，以及它在列表里占的那块矩形（窗口坐标）。 */
private data class ViewerTarget(val path: String, val origin: Rect)

/**
 * 全屏看原图：从缩略图的位置长出来，支持双指缩放、放大后拖动、双击放大。
 *
 * 为什么不干脆用 Material 的共享元素动画：那套要求两个页面在同一个
 * [androidx.compose.animation.SharedTransitionLayout] 里，而全屏看图必须盖住状态栏和
 * 导航栏——只能开一个独立的对话框窗口。所以这里自己做：对话框关掉
 * decorFitsSystemWindows 之后，它的坐标系和列表那边是同一套窗口坐标，
 * 拿缩略图的 boundsInRoot 直接当动画起点就对得上。
 */
@Composable
private fun ImageViewer(
    path: String,
    origin: Rect,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val file = remember(path) { chatImageFile(context.filesDir, path) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file.path, file.length()) {
        value = withContext(Dispatchers.IO) { decodeChatImage(file, VIEWER_PX) }
    }

    /*
     * 打开和关闭共用一条进度：0 = 停在缩略图的位置，1 = 全屏铺开。
     * 关闭时让它跑回 0 再真正退出——直接把对话框移除的话，
     * 遮罩和图片是"啪"地消失，正是这次要修的那个观感。
     *
     * 图还没解码完时进度压在 0：原图在 IO 线程上，先别动，等它到了再放大，
     * 否则会先按错误的比例铺开再跳一下尺寸。
     */
    var closing by remember(path) { mutableStateOf(false) }
    val ready = bitmap != null
    val progress by animateFloatAsState(
        targetValue = if (closing || !ready) 0f else 1f,
        /*
         * 两个方向都用减速曲线。
         *
         * 这里和页面转场不一样：页面出场是淡出，加速消失无所谓；而这条动画有
         * 落点，必须"减速贴到"缩略图上。用 ExitEasing 的话最后几帧是最高速，
         * 冲到底再被抽走，看着就是收尾跳了一下。
         */
        animationSpec = if (closing) MemiMotion.morphExitSpec() else MemiMotion.morphEnterSpec(),
        label = "viewerProgress",
    )
    val close = { closing = true }

    /*
     * 收回去之后才真正拆掉对话框。
     *
     * 早先是挂在动画的 finishedListener 上直接 dismiss 的，结果进度归零的那一帧
     * 根本来不及画：对话框在它之前就被移除了，观众看到的最后一帧是"还差一点点
     * 没落到缩略图上"的样子，接上列表就显得闪了一下。这里等进度确实到 0，
     * 再让过一帧把终态画上去，然后才收窗口。
     *
     * 顺带也覆盖了"还没铺开就关"和"原图解码失败"——那时进度本来就是 0，
     * 不会留一层看不见的遮罩把界面挡住。
     */
    LaunchedEffect(closing) {
        if (!closing) return@LaunchedEffect
        snapshotFlow { progress }.first { it <= 0.001f }
        withFrameNanos { }
        onDismiss()
    }

    // 缩放状态按图片重置：换一张图不该继承上一张的放大倍数。
    var zoom by remember(path) { mutableFloatStateOf(1f) }
    var pan by remember(path) { mutableStateOf(Offset.Zero) }
    // 图片容器的实际尺寸，缩放时用来把平移量钳在"不露出底色"的范围内。
    var boxSize by remember(path) { mutableStateOf(Size.Zero) }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val screen = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
            val target = remember(screen, bitmap) {
                fitRect(bitmap, screen, with(density) { VIEWER_PADDING.toPx() })
            }
            val rect = lerpRect(origin, target, progress)

            // 遮罩自己一层：点空白处关闭，缩放中的图不跟着一起变暗。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = VIEWER_SCRIM * progress))
                    .pointerInput(Unit) { detectTapGestures { close() } },
            )

            bitmap?.let { image ->
                Box(
                    modifier = Modifier
                        .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                        .size(
                            width = with(density) { rect.width.toDp() },
                            height = with(density) { rect.height.toDp() },
                        )
                        .onSizeChanged { boxSize = it.toSize() }
                        .graphicsLayer {
                            // 缩放和平移也跟着进度收敛：放大状态下关闭时，
                            // 图是"一边缩小一边飞回缩略图"，而不是把一张 5 倍大的图
                            // 硬塞进小框里再消失。progress = 1 时就是用户当前的缩放。
                            val settle = progress
                            val settledZoom = 1f + (zoom - 1f) * settle
                            scaleX = settledZoom
                            scaleY = settledZoom
                            translationX = pan.x * settle
                            translationY = pan.y * settle
                            // 圆角同样跟进度走：收到最后正好等于缩略图那个 16dp。
                            // 终态若还是直角，对话框一撤四角被换成圆角，就是那个"闪一下"。
                            shape = RoundedCornerShape(IMAGE_CORNER * (1f - settle))
                            clip = true
                        }
                        // 双指缩放 + 放大后拖动。panZoomLock 让单指拖动只在已经放大时才平移，
                        // 否则一放大就会跟着手指乱跑。
                        .pointerInput(Unit) {
                            detectTransformGestures(panZoomLock = true) { centroid, gesturePan, gestureZoom, _ ->
                                // 先把旧的缩放值取出来：直接改 zoom 之后再算锚点补偿，
                                // (zoom - next) 已经是 0，补偿就白做了。
                                val previous = zoom
                                val next = (previous * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                /*
                                 * 这个 pointerInput 排在 graphicsLayer 后面，也就是在缩放过的
                                 * 层里面——它拿到的坐标已经被那一层反向变换过。放大 2.5 倍时，
                                 * 手指在屏幕上走 25px，这里只读到 10px。直接当成平移量用，
                                 * 图就只走手指的 1/zoom，正是"拖动不跟手"的原因。
                                 * 平移量是父空间的，所以要乘回缩放倍数。
                                 */
                                val moved = zoomAt(pan, previous, next, centroid - boxCenter(boxSize)) +
                                    gesturePan * previous
                                zoom = next
                                pan = clampPan(moved, next, boxSize)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = {
                                    // 放大了先回正，没放大才关：这样点一下不会误关掉正在细看的图。
                                    if (zoom > MIN_ZOOM + 0.01f) {
                                        zoom = MIN_ZOOM
                                        pan = Offset.Zero
                                    } else {
                                        close()
                                    }
                                },
                                onDoubleTap = { tap ->
                                    if (zoom > MIN_ZOOM + 0.01f) {
                                        zoom = MIN_ZOOM
                                        pan = Offset.Zero
                                    } else {
                                        // 双击放大到点击处，而不是图片中心——主流做法都是这样，
                                        // 想看哪块点哪块。
                                        val pivot = tap - boxCenter(boxSize)
                                        pan = clampPan(
                                            zoomAt(pan, zoom = zoom, next = DOUBLE_TAP_ZOOM, pivot = pivot),
                                            DOUBLE_TAP_ZOOM,
                                            boxSize,
                                        )
                                        zoom = DOUBLE_TAP_ZOOM
                                    }
                                },
                            )
                        },
                ) {
                    Image(
                        bitmap = image,
                        contentDescription = "图片",
                        /*
                         * 全程 Crop：容器比例在动画中从缩略图渐变到原图，
                         * Crop 在起点正好等于缩略图的裁切结果（两者矩形一致），
                         * 在终点因为容器就是原图比例，Crop 等价于 Fit。
                         * 用 Fit 反而会在起点留出黑边，看起来像"先缩进一个框里再撑开"。
                         */
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/** 原图铺进屏幕：等比缩放到装得下，居中。 */
private fun fitRect(image: ImageBitmap?, screen: Size, padding: Float): Rect {
    val availableWidth = (screen.width - padding * 2f).coerceAtLeast(1f)
    val availableHeight = (screen.height - padding * 2f).coerceAtLeast(1f)
    if (image == null) return Rect(Offset.Zero, screen)
    val ratio = image.width.toFloat() / image.height.coerceAtLeast(1)
    var width = availableWidth
    var height = width / ratio
    if (height > availableHeight) {
        height = availableHeight
        width = height * ratio
    }
    val left = (screen.width - width) / 2f
    val top = (screen.height - height) / 2f
    return Rect(left, top, left + width, top + height)
}

private fun lerpRect(from: Rect, to: Rect, fraction: Float): Rect = Rect(
    left = from.left + (to.left - from.left) * fraction,
    top = from.top + (to.top - from.top) * fraction,
    right = from.right + (to.right - from.right) * fraction,
    bottom = from.bottom + (to.bottom - from.bottom) * fraction,
)

private fun boxCenter(size: Size): Offset = Offset(size.width / 2f, size.height / 2f)

/**
 * 以 [pivot]（相对容器中心，内容空间）为锚点把缩放从 [zoom] 换到 [next]，
 * 算出新的平移量，让锚点底下那块内容留在原地。
 *
 * 推导：设屏幕位置 P、平移 t、缩放 s、容器中心 c，则 P = c + t + s·(x - c)。
 * 锚点 x 固定时，要让 P 不变：
 *   c + t + s·(x - c) = c + t' + s'·(x - c)
 *   t' = t + (s - s')·(x - c)
 * 注意 t 是父空间的量、x 是内容空间的量，两者不能直接相减——
 * 所以这里乘的是缩放差，而不是写成 (x - c) - ((x - c) - t)·(s'/s)。
 */
private fun zoomAt(pan: Offset, zoom: Float, next: Float, pivot: Offset): Offset =
    pan + pivot * (zoom - next)

/** 平移量钳在缩放后的余量内，别把图拖出边框露出底色。 */
private fun clampPan(value: Offset, zoom: Float, size: Size): Offset {
    if (zoom <= MIN_ZOOM) return Offset.Zero
    val maxX = (zoom - 1f) * size.width / 2f
    val maxY = (zoom - 1f) * size.height / 2f
    return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
}

/** 采样解码：聊天图片最大也就 1024，这里主要防的是被外部替换成大图的情况。 */
internal fun decodeChatImage(file: File, maxPx: Int): ImageBitmap? {
    if (!file.isFile || file.length() <= 0L) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
}

internal const val THUMBNAIL_PX = 1024
private const val VIEWER_PX = 2048

/** 全屏看图的遮罩浓度、图片四周留白、缩放范围。 */
private const val VIEWER_SCRIM = 0.94f
private val VIEWER_PADDING = 12.dp
private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** 缩略图的比例范围：低于 0.72 的长截图会被裁，高于 1.6 的宽图也会被裁。 */
private const val MIN_IMAGE_RATIO = 0.72f
private const val MAX_IMAGE_RATIO = 1.6f

/**
 * 聊天图片的圆角。
 *
 * 缩略图和全屏看图共用同一个值：全屏那张收到最后必须和缩略图的轮廓严丝合缝，
 * 否则对话框一撤，四角会从直角被换成圆角，看着像闪了一下。
 */
private val IMAGE_CORNER = 16.dp

/**
 * 播报动效：三根高低起伏的小竖条。
 * 语义上就是"正在说话"，比一个 X 更容易读懂；点一下仍然可以停。
 *
 * 性能注意：高度写死 13dp，动画只改 [graphicsLayer] 的 `scaleY`（锚点在底部）。
 * 之前是每帧写 `Modifier.height(动画值)`，等于每帧强制一次测量 + 一次布局，
 * 而且三条各自触发。现在读值发生在绘制阶段，只重绘、不重组、不测量。
 */
@Composable
private fun SpeakingBars(tint: Color) {
    val transition = rememberInfiniteTransition(label = "speaking")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(3) { index ->
            val scale by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    // 三条错开一点周期，看起来才像在说话，不像一起闪。
                    animation = tween(
                        durationMillis = 380 + index * 110,
                        easing = FastOutSlowInEasing,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar$index",
            )
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(13.dp)
                    .graphicsLayer {
                        scaleY = scale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint),
            )
        }
    }
}

@Composable
private fun RecallChip(count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Rounded.AutoAwesome,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "想起了 $count 段记忆",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

@Composable
private fun ThinkingBubble(
    phase: AgentPhase?,
    settledBubbles: List<String>,
    streamingText: String,
    recalledCount: Int,
    skillName: String?,
    mood: Mood,
    avatarId: String,
    avatarPath: String?,
    maxWidth: Dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        MemiAvatar(
            size = 30.dp,
            mood = mood,
            avatarId = avatarId,
            customAvatarPath = avatarPath,
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.widthIn(max = maxWidth)) {
            if (skillName != null || recalledCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (skillName != null) {
                        TagPill(
                            text = skillName,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (recalledCount > 0) RecallChip(recalledCount)
                }
                Spacer(Modifier.height(4.dp))
            }
            // 已经说完、还没落库的那几条先摆出来：连发时不能让上一条凭空消失。
            settledBubbles.forEach { text ->
                StreamingBubbleBox(text = text, showPhase = false, phase = null)
                Spacer(Modifier.height(6.dp))
            }
            StreamingBubbleBox(
                text = streamingText,
                showPhase = true,
                phase = phase,
            )
        }
    }
}

@Composable
private fun StreamingBubbleBox(
    text: String,
    showPhase: Boolean,
    phase: AgentPhase?,
) {
    // 和落库后的气泡保持同一套形状与描边：流式草稿和真消息之间不能有"跳一下"的落差。
    val shape = RoundedCornerShape(topStart = 5.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 20.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
                shape = shape,
            )
            .padding(horizontal = 15.dp, vertical = 12.dp),
    ) {
        Column {
            if (showPhase && phase != null) {
                PhaseIndicator(label = phase.label)
            }
            if (text.isNotEmpty()) {
                if (showPhase && phase != null) Spacer(Modifier.height(8.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

private fun Mood.label(): String = when (this) {
    Mood.CALM -> "平静"
    Mood.HAPPY -> "开心"
    Mood.EXCITED -> "雀跃"
    Mood.GENTLE -> "柔软"
    Mood.CONCERNED -> "担心你"
    Mood.SULKY -> "有点小别扭"
    Mood.SLEEPY -> "困困的"
}

/**
 * 是否贴着底部。留两行余量：正在输入的气泡会让总条数变化，
 * 判得太严会一直判定"用户翻上去了"，反而不再跟随。
 */
private fun LazyListState.isPinnedToBottom(): Boolean {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return true
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index >= info.totalItemsCount - 2
}

