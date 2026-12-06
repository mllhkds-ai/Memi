package com.memi.feature.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memi.domain.model.MessageBlock
import com.memi.ui.motion.MemiMotion
import com.memi.ui.motion.pressScale
import com.memi.ui.motion.rememberLastNonNull
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 录音浮层的屏幕坐标几何信息（root 坐标系）。
 *
 * 按住底部"按住 说话"条拖动时，直接与浮层中「✕ 取消」「文 转文字」圆钮及底部弧形发送区
 * 的实际屏幕边界对齐，避免写死像素距离造成手滑位置与高亮提示对不上。
 */
@Stable
internal class VoiceOverlayGeometry {
    var cancelBounds by mutableStateOf(Rect.Zero)
    var transcribeBounds by mutableStateOf(Rect.Zero)
    var dockTopY by mutableFloatStateOf(0f)
}

/**
 * 融合式对话输入栏（参考微信双态融合 + 实时反馈设计）。
 *
 * - 左侧固定「声波 / 键盘」切换键，文本与大语音条两种形态可随时一键切换，且共享同一份文字草稿与待发图片；
 * - 文本态下「发送」按钮只在有文字或待发图片时弹性出现，空置时把横向宽度完整让给输入框；
 * - 语音态下长按整条「按住 说话」即可进入微信式录音浮层，支持「松手发送 / 左滑取消 / 右滑转文字」，
 *   转文字结果自动回填进输入框并聚焦，方便继续编辑或补充图片后再发送。
 */
@Composable
internal fun ChatInputBar(
    input: String,
    inputMode: ChatInputMode,
    enabled: Boolean,
    placeholder: String,
    onInputChange: (String) -> Unit,
    onClearInput: () -> Unit,
    onToggleInputMode: () -> Unit,
    onSwitchToTextAndFocus: () -> Unit,
    focusInputTick: Int,
    onSend: () -> Unit,
    pendingImage: MessageBlock.Image?,
    onRemoveImage: () -> Unit,
    isRecording: Boolean,
    isTranscribing: Boolean,
    isTranscribingToInput: Boolean,
    dragZone: VoiceReleaseAction,
    voiceEnabled: Boolean,
    overlayGeometry: VoiceOverlayGeometry,
    onVoicePressStart: () -> Unit,
    onVoiceDragZoneChange: (VoiceReleaseAction) -> Unit,
    onVoicePressFinish: (VoiceReleaseAction) -> Unit,
    onVoicePressCancel: () -> Unit,
    imageEnabled: Boolean,
    imageImporting: Boolean,
    imageSupported: Boolean,
    onImageClick: () -> Unit,
    inputHint: String?,
    onDismissInputHint: () -> Unit,
) {
    val canSend = (input.isNotBlank() || pendingImage != null) && enabled && !isTranscribing
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(inputHint) {
        if (inputHint != null) {
            delay(2_200)
            onDismissInputHint()
        }
    }

    // 切到语音态时主动收起键盘；切回文本时的聚焦交给 FusedTextField 自身挂载后执行。
    LaunchedEffect(inputMode) {
        if (inputMode == ChatInputMode.VOICE) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        // 用页面底色而不是卡片色：宽屏上「白色输入区 + 米色页面」会在内容栏边界切出一条竖线。
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        Column {
            // 就近微提示条（如"说话时间太短"）：紧贴输入栏上方出现，不打断上方对话流。
            val lastHint = rememberLastNonNull(inputHint)
            AnimatedVisibility(
                visible = inputHint != null,
                enter = fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                    expandVertically(
                        animationSpec = tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing),
                        expandFrom = Alignment.Bottom,
                    ),
                exit = fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                    shrinkVertically(
                        animationSpec = tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing),
                        shrinkTowards = Alignment.Bottom,
                    ),
                label = "inputHint",
            ) {
                if (lastHint != null) {
                    InputHintStrip(text = lastHint, onDismiss = onDismissInputHint)
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
            )

            // 待发图片条：从 0 高度展开，而不是把输入区"顶"一下。
            AnimatedVisibility(
                visible = pendingImage != null,
                enter = fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                    expandVertically(
                        animationSpec = tween(
                            MemiMotion.ContentEnterMillis,
                            easing = MemiMotion.StandardEasing,
                        ),
                        expandFrom = Alignment.Top,
                    ),
                exit = fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                    shrinkVertically(
                        animationSpec = tween(
                            MemiMotion.ContentExitMillis,
                            easing = MemiMotion.ExitEasing,
                        ),
                        shrinkTowards = Alignment.Top,
                    ),
                label = "pendingImage",
            ) {
                val lastImage = rememberLastNonNull(pendingImage)
                if (lastImage != null) {
                    PendingImageStrip(image = lastImage, onRemove = onRemoveImage)
                }
            }

            // 语音模式下若还有未发出的文字草稿，保留可点可清的胶囊提示，让文本与语音状态始终互通。
            val showDraftChip = inputMode == ChatInputMode.VOICE &&
                input.isNotBlank() &&
                !isRecording &&
                !isTranscribing
            val lastDraft = rememberLastNonNull(input.takeIf { it.isNotBlank() })
            AnimatedVisibility(
                visible = showDraftChip,
                enter = fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                    expandVertically(
                        animationSpec = tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing),
                        expandFrom = Alignment.Top,
                    ),
                exit = fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                    shrinkVertically(
                        animationSpec = tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing),
                        shrinkTowards = Alignment.Top,
                    ),
                label = "voiceDraftChip",
            ) {
                if (lastDraft != null) {
                    VoiceDraftStrip(
                        draft = lastDraft,
                        onEdit = onSwitchToTextAndFocus,
                        onClear = onClearInput,
                    )
                }
            }

            Row(
                modifier = Modifier.padding(
                    horizontal = MemiDimens.ScreenGutter,
                    vertical = 10.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InputModeToggleButton(
                    mode = inputMode,
                    enabled = enabled && !isRecording && !isTranscribing,
                    onClick = onToggleInputMode,
                )
                Spacer(Modifier.width(8.dp))

                /*
                 * 文本输入框 ↔ 微信式「按住 说话」胶囊。
                 * 录音期间 inputMode 保持 VOICE 不变，只在松手进入"转文字"后才切回 TEXT，
                 * 因此手指按在 VoiceHoldBar 上时该节点不会被 AnimatedContent 卸载。
                 */
                AnimatedContent(
                    targetState = inputMode,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        (
                            fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                                scaleIn(
                                    initialScale = 0.96f,
                                    animationSpec = tween(
                                        MemiMotion.ContentEnterMillis,
                                        easing = MemiMotion.StandardEasing,
                                    ),
                                )
                            ).togetherWith(
                            fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                                scaleOut(
                                    targetScale = 0.96f,
                                    animationSpec = tween(
                                        MemiMotion.ContentExitMillis,
                                        easing = MemiMotion.ExitEasing,
                                    ),
                                ),
                        )
                    },
                    contentAlignment = Alignment.Center,
                    label = "inputModeContent",
                ) { mode ->
                    if (mode == ChatInputMode.TEXT) {
                        FusedTextField(
                            input = input,
                            enabled = enabled,
                            placeholder = placeholder,
                            canSend = canSend,
                            isTranscribingToInput = isTranscribing && isTranscribingToInput,
                            focusInputTick = focusInputTick,
                            onInputChange = onInputChange,
                            onSend = onSend,
                        )
                    } else {
                        VoiceHoldBar(
                            enabled = voiceEnabled,
                            isRecording = isRecording,
                            isTranscribing = isTranscribing && !isTranscribingToInput,
                            dragZone = dragZone,
                            hasTextDraft = input.isNotBlank(),
                            hasPendingImage = pendingImage != null,
                            overlayGeometry = overlayGeometry,
                            onStart = onVoicePressStart,
                            onDragZoneChange = onVoiceDragZoneChange,
                            onFinish = onVoicePressFinish,
                            onCancel = onVoicePressCancel,
                        )
                    }
                }

                Spacer(Modifier.width(6.dp))
                ImagePickButton(
                    enabled = imageEnabled && !isRecording,
                    importing = imageImporting,
                    supported = imageSupported,
                    onClick = onImageClick,
                )

                // 有待发文字或图片时，发送键弹性出现；空置时自动收起，把空间还给输入区。
                AnimatedVisibility(
                    visible = canSend,
                    enter = fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                        expandHorizontally(
                            animationSpec = tween(
                                MemiMotion.ContentEnterMillis,
                                easing = MemiMotion.StandardEasing,
                            ),
                            expandFrom = Alignment.Start,
                        ) +
                        scaleIn(
                            initialScale = 0.65f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                        ),
                    exit = fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                        shrinkHorizontally(
                            animationSpec = tween(
                                MemiMotion.ContentExitMillis,
                                easing = MemiMotion.ExitEasing,
                            ),
                            shrinkTowards = Alignment.Start,
                        ) +
                        scaleOut(
                            targetScale = 0.65f,
                            animationSpec = tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing),
                        ),
                    label = "sendButton",
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(6.dp))
                        val sendInteraction = remember { MutableInteractionSource() }
                        FilledIconButton(
                            onClick = onSend,
                            enabled = canSend,
                            modifier = Modifier
                                .size(44.dp)
                                .pressScale(sendInteraction),
                            shape = CircleShape,
                            interactionSource = sendInteraction,
                        ) {
                            Icon(
                                Icons.Rounded.ArrowUpward,
                                contentDescription = "发送",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 左侧「语音 / 键盘」模式切换键，参考微信输入栏左侧图标：
 * 文本态展示声波圆环图标，语音态展示键盘图标。
 */
@Composable
private fun InputModeToggleButton(
    mode: ChatInputMode,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (mode == ChatInputMode.VOICE) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Container)
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "modeToggleBg",
    )
    val tint by animateColorAsState(
        targetValue = if (mode == ChatInputMode.VOICE) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "modeToggleTint",
    )
    Box(
        modifier = Modifier
            .size(42.dp)
            .pressScale(interaction, pressedScale = 0.92f)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = if (mode == ChatInputMode.TEXT) {
                    "切换到按住说话"
                } else {
                    "切换到键盘输入"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                (
                    fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)) +
                        scaleIn(initialScale = 0.75f)
                    ).togetherWith(
                    fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                        scaleOut(targetScale = 0.75f),
                )
            },
            label = "modeToggleIcon",
        ) { current ->
            if (current == ChatInputMode.TEXT) {
                WeChatVoiceWaveIcon(
                    tint = if (enabled) tint else tint.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Keyboard,
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = if (enabled) tint else tint.copy(alpha = 0.45f),
                )
            }
        }
    }
}

/** 微信风格的圆形声波图标：外圈细环 + 左侧向右侧扩散的三段弧波。 */
@Composable
private fun WeChatVoiceWaveIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        val radius = size.minDimension / 2f - stroke / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            color = tint,
            radius = radius,
            center = center,
            style = Stroke(width = stroke),
        )
        // 左侧小圆点 + 两道向右展开的弧，一眼可辨为语音输入。
        val originX = center.x - radius * 0.38f
        drawCircle(
            color = tint,
            radius = 1.35.dp.toPx(),
            center = Offset(originX + 1.dp.toPx(), center.y),
        )
        val arc1Radius = radius * 0.34f
        drawArc(
            color = tint,
            startAngle = -42f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = Offset(originX - arc1Radius * 0.25f, center.y - arc1Radius),
            size = Size(arc1Radius * 2f, arc1Radius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        val arc2Radius = radius * 0.62f
        drawArc(
            color = tint,
            startAngle = -44f,
            sweepAngle = 88f,
            useCenter = false,
            topLeft = Offset(originX - arc2Radius * 0.28f, center.y - arc2Radius),
            size = Size(arc2Radius * 2f, arc2Radius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun FusedTextField(
    input: String,
    enabled: Boolean,
    placeholder: String,
    canSend: Boolean,
    isTranscribingToInput: Boolean,
    focusInputTick: Int,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focusInputTick) {
        if (focusInputTick > 0 && enabled && !isTranscribingToInput) {
            // 等 AnimatedContent 将输入框挂上节点后再请求焦点，避免首帧抛未初始化异常。
            withFrameNanos { }
            try {
                focusRequester.requestFocus()
                keyboardController?.show()
            } catch (_: IllegalStateException) {
            }
        }
    }
    val fieldBorder by animateColorAsState(
        targetValue = when {
            isTranscribingToInput -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
            focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else -> Color.Transparent
        },
        animationSpec = tween(
            MemiMotion.ColorMillis,
            easing = MemiMotion.StandardEasing,
        ),
        label = "fieldBorder",
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Container),
        border = BorderStroke(1.dp, fieldBorder),
    ) {
        val textState = rememberTextFieldState(input)
        LaunchedEffect(input) {
            if (textState.text.toString() != input) {
                textState.setTextAndPlaceCursorAtEnd(input)
            }
        }
        LaunchedEffect(textState) {
            snapshotFlow { textState.text.toString() }
                .distinctUntilChanged()
                .collect { onInputChange(it) }
        }
        Column {
            BasicTextField(
                state = textState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp, max = 120.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                enabled = enabled && !isTranscribingToInput,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                onKeyboardAction = KeyboardActionHandler {
                    if (canSend) onSend()
                },
                decorator = TextFieldDecorator { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (textState.text.isEmpty() && !isTranscribingToInput) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = MemiTextAlpha.Tertiary,
                                ),
                            )
                        }
                        if (textState.text.isEmpty() && isTranscribingToInput) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TranscribingDots(color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "正在将语音转为文字…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            innerTextField()
                        }
                    }
                },
            )
            // 如果原有草稿非空、又追加了一段转文字，在下方轻提示，不遮挡原文。
            AnimatedVisibility(
                visible = isTranscribingToInput && textState.text.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
                label = "appendTranscribing",
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TranscribingDots(color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "正在识别追加内容…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/**
 * 微信风格「按住 说话」宽胶囊。
 *
 * 使用 [awaitEachGesture] + `change.consume()` 锁住触摸事件，防止侧栏抽屉拖拽在按住时抢走手势；
 * 移动过程直接与 [VoiceOverlayGeometry] 里的真实浮层坐标对比，实现丝滑的
 * 「底部松手发送 / 左上松手取消 / 右上松手转文字」。
 */
@Composable
private fun VoiceHoldBar(
    enabled: Boolean,
    isRecording: Boolean,
    isTranscribing: Boolean,
    dragZone: VoiceReleaseAction,
    hasTextDraft: Boolean,
    hasPendingImage: Boolean,
    overlayGeometry: VoiceOverlayGeometry,
    onStart: () -> Unit,
    onDragZoneChange: (VoiceReleaseAction) -> Unit,
    onFinish: (VoiceReleaseAction) -> Unit,
    onCancel: () -> Unit,
) {
    val currentStart by rememberUpdatedState(onStart)
    val currentDragZoneChange by rememberUpdatedState(onDragZoneChange)
    val currentFinish by rememberUpdatedState(onFinish)
    val currentCancel by rememberUpdatedState(onCancel)
    val density = LocalDensity.current
    var barOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    val scale by animateFloatAsState(
        targetValue = if (isRecording) 0.97f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "voiceBarScale",
    )
    val containerColor by animateColorAsState(
        targetValue = when {
            isTranscribing -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            isRecording && dragZone == VoiceReleaseAction.CANCEL ->
                MaterialTheme.colorScheme.errorContainer
            isRecording && dragZone == VoiceReleaseAction.CONVERT_TO_TEXT ->
                MaterialTheme.colorScheme.secondaryContainer
            isRecording -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "voiceBarBg",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            isTranscribing -> MaterialTheme.colorScheme.onPrimaryContainer
            isRecording && dragZone == VoiceReleaseAction.CANCEL ->
                MaterialTheme.colorScheme.onErrorContainer
            isRecording && dragZone == VoiceReleaseAction.CONVERT_TO_TEXT ->
                MaterialTheme.colorScheme.onSecondaryContainer
            isRecording -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "voiceBarContent",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isRecording && dragZone == VoiceReleaseAction.CANCEL ->
                MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
            isRecording -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "voiceBarBorder",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onGloballyPositioned { coords ->
                barOriginInRoot = coords.positionInRoot()
                barWidthPx = coords.size.width.toFloat()
            }
            .pointerInput(enabled, isTranscribing) {
                if (!enabled || isTranscribing) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var activeZone = VoiceReleaseAction.SEND
                    currentDragZoneChange(activeZone)
                    currentStart()
                    var decided = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            // 吃掉位移事件，防止侧栏抽屉拖拽在按住期间抢走手势。
                            change.consume()
                            if (!change.pressed) break
                            val pointerRoot = barOriginInRoot + change.position
                            val nextZone = resolveVoiceDragZone(
                                pointerRoot = pointerRoot,
                                localOffset = change.position,
                                barWidthPx = barWidthPx,
                                geometry = overlayGeometry,
                                density = density,
                            )
                            if (nextZone != activeZone) {
                                activeZone = nextZone
                                currentDragZoneChange(nextZone)
                            }
                        }
                        decided = true
                        currentFinish(activeZone)
                    } finally {
                        if (!decided) currentCancel()
                    }
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = "按住说话，松手发送，上滑左侧取消，上滑右侧转文字"
            },
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                isTranscribing -> {
                    TranscribingDots(color = contentColor)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在识别并发送…",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = contentColor,
                    )
                }
                isRecording -> {
                    Icon(
                        imageVector = when (dragZone) {
                            VoiceReleaseAction.CANCEL -> Icons.Rounded.Close
                            VoiceReleaseAction.CONVERT_TO_TEXT -> Icons.Rounded.Edit
                            VoiceReleaseAction.SEND -> Icons.Rounded.Mic
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = contentColor,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when (dragZone) {
                            VoiceReleaseAction.CANCEL -> "松手取消"
                            VoiceReleaseAction.CONVERT_TO_TEXT -> "松手转文字"
                            VoiceReleaseAction.SEND -> when {
                                hasTextDraft -> "松手追加文字"
                                hasPendingImage -> "松手配图发送"
                                else -> "松手发送"
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = contentColor,
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (enabled) MaterialTheme.colorScheme.primary else contentColor,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            !enabled -> "配置模型后可用语音"
                            hasTextDraft -> "按住 追加语音"
                            hasPendingImage -> "按住 配图说话"
                            else -> "按住 说话"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = contentColor,
                    )
                }
            }
        }
    }
}

private fun resolveVoiceDragZone(
    pointerRoot: Offset,
    localOffset: Offset,
    barWidthPx: Float,
    geometry: VoiceOverlayGeometry,
    density: Density,
): VoiceReleaseAction {
    val hitSlopPx = with(density) { 26.dp.toPx() }
    val fallbackUpPx = with(density) { 64.dp.toPx() }

    if (geometry.cancelBounds != Rect.Zero &&
        geometry.cancelBounds.inflate(hitSlopPx).contains(pointerRoot)
    ) {
        return VoiceReleaseAction.CANCEL
    }
    if (geometry.transcribeBounds != Rect.Zero &&
        geometry.transcribeBounds.inflate(hitSlopPx).contains(pointerRoot)
    ) {
        return VoiceReleaseAction.CONVERT_TO_TEXT
    }
    if (geometry.dockTopY > 0f) {
        if (pointerRoot.y < geometry.dockTopY) {
            val midX = if (geometry.cancelBounds != Rect.Zero && geometry.transcribeBounds != Rect.Zero) {
                (geometry.cancelBounds.center.x + geometry.transcribeBounds.center.x) / 2f
            } else {
                pointerRoot.x
            }
            return if (pointerRoot.x <= midX) {
                VoiceReleaseAction.CANCEL
            } else {
                VoiceReleaseAction.CONVERT_TO_TEXT
            }
        }
        return VoiceReleaseAction.SEND
    }
    // 浮层首帧尚未测量完成时的兜底判定：上滑左取消、上滑右转文字。
    if (localOffset.y < -fallbackUpPx) {
        return if (localOffset.x <= barWidthPx / 2f) {
            VoiceReleaseAction.CANCEL
        } else {
            VoiceReleaseAction.CONVERT_TO_TEXT
        }
    }
    return VoiceReleaseAction.SEND
}

/**
 * 微信式语音录制浮层。
 *
 * 纯展示层，不挂载任何手势拦截器，触摸始终由底部 [VoiceHoldBar] 持续消费，保证滑出滑入流畅不中断。
 * 包含：
 * 1. 半透明遮罩聚焦视线；
 * 2. 随实时麦克风振幅跳动的气泡声波与计时/倒计时提示；
 * 3. 左右悬浮圆钮「✕ 取消」「文 转文字」，进入热区弹性放大并伴随触觉反馈；
 * 4. 底部弧形发送区，明确展示「松手发送 / 上滑提示」。
 */
@Composable
internal fun VoiceRecordingOverlay(
    isRecording: Boolean,
    amplitude: Float,
    dragZone: VoiceReleaseAction,
    hasTextDraft: Boolean,
    hasPendingImage: Boolean,
    geometry: VoiceOverlayGeometry,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var wasRecording by remember { mutableStateOf(false) }
    var lastHapticZone by remember { mutableStateOf(VoiceReleaseAction.SEND) }

    LaunchedEffect(isRecording) {
        if (isRecording && !wasRecording) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            lastHapticZone = VoiceReleaseAction.SEND
        }
        wasRecording = isRecording
    }
    LaunchedEffect(dragZone, isRecording) {
        if (isRecording && dragZone != lastHapticZone) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            lastHapticZone = dragZone
        }
    }

    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(isRecording) {
        if (!isRecording) {
            seconds = 0
            return@LaunchedEffect
        }
        seconds = 0
        while (true) {
            delay(1_000)
            seconds += 1
        }
    }

    // 退场动画期间记住最后一次的拖拽区，避免气泡颜色在淡出瞬间跳回默认色。
    val visibleZone = if (isRecording) dragZone else lastHapticZone

    AnimatedVisibility(
        visible = isRecording,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(tween(MemiMotion.ContentEnterMillis, easing = MemiMotion.StandardEasing)),
        exit = fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)),
        label = "voiceOverlay",
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.54f)),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VoiceWaveformBubble(
                    amplitude = amplitude,
                    seconds = seconds,
                    dragZone = visibleZone,
                )

                Spacer(Modifier.height(14.dp))

                // 明确的状态提示：让用户一眼看清当前松手会发生什么。
                val promptText = when (visibleZone) {
                    VoiceReleaseAction.CANCEL -> "松手取消发送"
                    VoiceReleaseAction.CONVERT_TO_TEXT -> "松手转为文字，可编辑后发送"
                    VoiceReleaseAction.SEND -> when {
                        hasTextDraft -> "松手追加到输入框"
                        hasPendingImage -> "松手配图发送"
                        else -> "松手发送"
                    }
                }
                val promptColor by animateColorAsState(
                    targetValue = when (visibleZone) {
                        VoiceReleaseAction.CANCEL -> Color(0xFFFFB4AB)
                        VoiceReleaseAction.CONVERT_TO_TEXT -> Color.White
                        VoiceReleaseAction.SEND -> Color.White.copy(alpha = 0.92f)
                    },
                    animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
                    label = "overlayPromptColor",
                )
                Text(
                    text = promptText,
                    style = MaterialTheme.typography.titleSmall,
                    color = promptColor,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(26.dp))

                // 左右悬浮操作靶区：✕ 取消（左） / 文 转文字（右）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 42.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OverlayActionTarget(
                        label = "取消",
                        activeLabel = "松手取消",
                        active = visibleZone == VoiceReleaseAction.CANCEL,
                        activeContainerColor = MaterialTheme.colorScheme.error,
                        activeContentColor = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.onGloballyPositioned {
                            geometry.cancelBounds = it.boundsInRoot()
                        },
                    ) { color ->
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "取消录音",
                            modifier = Modifier.size(26.dp),
                            tint = color,
                        )
                    }

                    OverlayActionTarget(
                        label = "转文字",
                        activeLabel = "转文字",
                        active = visibleZone == VoiceReleaseAction.CONVERT_TO_TEXT,
                        activeContainerColor = MaterialTheme.colorScheme.surface,
                        activeContentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.onGloballyPositioned {
                            geometry.transcribeBounds = it.boundsInRoot()
                        },
                    ) { color ->
                        Text(
                            text = "文",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = color,
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))

                // 底部弧形说话区（微信经典底部弧面）
                BottomSpeakingDock(
                    active = visibleZone == VoiceReleaseAction.SEND,
                    hasTextDraft = hasTextDraft,
                    hasPendingImage = hasPendingImage,
                    onTopChanged = { topY -> geometry.dockTopY = topY },
                )
            }
        }
    }
}

@Composable
private fun VoiceWaveformBubble(
    amplitude: Float,
    seconds: Int,
    dragZone: VoiceReleaseAction,
) {
    val bubbleScale by animateFloatAsState(
        targetValue = if (dragZone == VoiceReleaseAction.SEND) 1f else 0.95f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "bubbleScale",
    )
    val bubbleBg by animateColorAsState(
        targetValue = when (dragZone) {
            VoiceReleaseAction.CANCEL -> MaterialTheme.colorScheme.error
            VoiceReleaseAction.CONVERT_TO_TEXT -> MaterialTheme.colorScheme.surface
            VoiceReleaseAction.SEND -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "bubbleBg",
    )
    val contentColor by animateColorAsState(
        targetValue = when (dragZone) {
            VoiceReleaseAction.CANCEL -> MaterialTheme.colorScheme.onError
            VoiceReleaseAction.CONVERT_TO_TEXT -> MaterialTheme.colorScheme.primary
            VoiceReleaseAction.SEND -> MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "bubbleContent",
    )
    val secondaryTextColor = when (dragZone) {
        VoiceReleaseAction.CONVERT_TO_TEXT -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> contentColor.copy(alpha = 0.88f)
    }

    Column(
        modifier = Modifier.graphicsLayer {
            scaleX = bubbleScale
            scaleY = bubbleScale
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            modifier = Modifier.widthIn(min = 196.dp, max = 250.dp),
            shape = RoundedCornerShape(24.dp),
            color = bubbleBg,
            shadowElevation = 6.dp,
            border = if (dragZone == VoiceReleaseAction.CONVERT_TO_TEXT) {
                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            } else {
                null
            },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LiveVoiceWaveform(
                    amplitude = amplitude,
                    barColor = contentColor,
                    modifier = Modifier
                        .width(148.dp)
                        .height(34.dp),
                )
                Spacer(Modifier.height(10.dp))
                val remaining = (120 - seconds).coerceAtLeast(0)
                val timeLabel = if (seconds >= 105) {
                    "还可说 $remaining 秒"
                } else {
                    formatVoiceTimer(seconds)
                }
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (seconds >= 105 && dragZone != VoiceReleaseAction.CANCEL) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        secondaryTextColor
                    },
                )
            }
        }
        // 气泡底部的指向小三角，随当前模式指向居中 / 偏左 / 偏右
        val pointerBias by animateFloatAsState(
            targetValue = when (dragZone) {
                VoiceReleaseAction.CANCEL -> -44f
                VoiceReleaseAction.CONVERT_TO_TEXT -> 44f
                VoiceReleaseAction.SEND -> 0f
            },
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "pointerBias",
        )
        Canvas(
            modifier = Modifier
                .size(width = 18.dp, height = 9.dp)
                .graphicsLayer { translationX = pointerBias },
        ) {
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width / 2f, size.height)
                close()
            }
            drawPath(path = path, color = bubbleBg)
        }
    }
}

/**
 * 实时声波柱状图：单次 [Canvas] 绘制 17 根圆角声波柱，零重组开销。
 * 中高两侧对称渐变，结合真实 RMS 音量与轻微的呼吸相位，说话有冲击感、停顿时也不死板。
 */
@Composable
private fun LiveVoiceWaveform(
    amplitude: Float,
    barColor: Color,
    modifier: Modifier = Modifier,
) {
    val smoothedAmplitude by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 85, easing = LinearEasing),
        label = "voiceAmp",
    )
    val transition = rememberInfiniteTransition(label = "voiceWavePhase")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    Canvas(modifier = modifier) {
        val barCount = 17
        val barWidth = 3.5.dp.toPx()
        val gap = (size.width - barCount * barWidth) / (barCount - 1).coerceAtLeast(1)
        val centerIndex = (barCount - 1) / 2f
        val maxH = size.height
        val minH = 5.dp.toPx()
        val cy = size.height / 2f
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        for (i in 0 until barCount) {
            val dist = abs(i - centerIndex) / centerIndex
            // 中间高、两侧渐收的钟形包络
            val envelope = 1f - 0.58f * dist * dist
            val ripple = 0.5f + 0.5f * sin((phase * 2f * PI + i * 0.72f).toFloat())
            val energy = (0.16f + smoothedAmplitude * 0.84f) * envelope * (0.45f + 0.55f * ripple)
            val barH = (minH + (maxH - minH) * energy).coerceIn(minH, maxH)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, cy - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = corner,
            )
        }
    }
}

@Composable
private fun OverlayActionTarget(
    label: String,
    activeLabel: String,
    active: Boolean,
    activeContainerColor: Color,
    activeContentColor: Color,
    modifier: Modifier = Modifier,
    iconContent: @Composable (Color) -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (active) 1.2f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "targetScale",
    )
    val bgColor by animateColorAsState(
        targetValue = if (active) activeContainerColor else Color.White.copy(alpha = 0.16f),
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "targetBg",
    )
    val fgColor by animateColorAsState(
        targetValue = if (active) activeContentColor else Color.White.copy(alpha = 0.88f),
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "targetFg",
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center,
        ) {
            iconContent(fgColor)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (active) activeLabel else label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (active) Color.White else Color.White.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun BottomSpeakingDock(
    active: Boolean,
    hasTextDraft: Boolean,
    hasPendingImage: Boolean,
    onTopChanged: (Float) -> Unit,
) {
    val dockColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            Color(0xFF28221D)
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "dockBg",
    )
    val rimColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        } else {
            Color.White.copy(alpha = 0.12f)
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "dockRim",
    )
    val primaryTextColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.onSurface
        } else {
            Color.White.copy(alpha = 0.6f)
        },
        animationSpec = tween(MemiMotion.ColorMillis, easing = MemiMotion.StandardEasing),
        label = "dockText",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(98.dp)
            .onGloballyPositioned { coords ->
                onTopChanged(coords.boundsInRoot().top)
            }
            .drawBehind {
                val arcDrop = 22.dp.toPx()
                val arcPeak = (-14).dp.toPx()
                val path = Path().apply {
                    moveTo(0f, arcDrop)
                    quadraticTo(size.width / 2f, arcPeak, size.width, arcDrop)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(path = path, color = dockColor)
                val rimPath = Path().apply {
                    moveTo(0f, arcDrop)
                    quadraticTo(size.width / 2f, arcPeak, size.width, arcDrop)
                }
                drawPath(
                    path = rimPath,
                    color = rimColor,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = when {
                    !active -> "移回此处可发送"
                    hasTextDraft -> "松手追加到输入框"
                    hasPendingImage -> "松手配图发送"
                    else -> "松手发送"
                },
                style = MaterialTheme.typography.titleSmall,
                color = primaryTextColor,
            )
            if (active) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "上滑左取消 · 上滑右转文字",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                )
            }
        }
    }
}

/** 语音识别等待中的三点波浪动效，仅在 Canvas 绘制块内读相位，零重组开销。 */
@Composable
private fun TranscribingDots(color: Color) {
    val transition = rememberInfiniteTransition(label = "transcribingDots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "transcribingPhase",
    )
    Canvas(modifier = Modifier.size(width = 22.dp, height = 8.dp)) {
        val step = 8.dp.toPx()
        val cy = size.height / 2f
        val baseRadius = 2.dp.toPx()
        repeat(3) { index ->
            val t = (phase + index * 0.22f) % 1f
            val wave = 0.5f + 0.5f * sin(t * 2f * PI.toFloat())
            drawCircle(
                color = color.copy(alpha = 0.35f + 0.65f * wave),
                radius = baseRadius * (0.75f + 0.35f * wave),
                center = Offset(baseRadius + index * step, cy),
            )
        }
    }
}

@Composable
private fun InputHintStrip(
    text: String,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onDismiss),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

/** 语音态下的文字草稿胶囊：提醒用户输入框里还有字，可一键切回去修改或清空。 */
@Composable
private fun VoiceDraftStrip(
    draft: String,
    onEdit: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = MemiDimens.ScreenGutter,
                end = MemiDimens.ScreenGutter,
                top = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onEdit),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "草稿：$draft",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清空草稿",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 待发送的图片：缩略图 + 右上角移除键。
 */
@Composable
private fun PendingImageStrip(image: MessageBlock.Image, onRemove: () -> Unit) {
    val context = LocalContext.current
    val file = remember(image.path) { chatImageFile(context.filesDir, image.path) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file.path, file.length()) {
        value = withContext(Dispatchers.IO) { decodeChatImage(file, THUMBNAIL_PX) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = MemiDimens.ScreenGutter,
                end = MemiDimens.ScreenGutter,
                top = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            bitmap?.let { preview ->
                Image(
                    bitmap = preview,
                    contentDescription = "待发送的图片",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "取消这张图",
                    modifier = Modifier.size(12.dp),
                    tint = Color.White,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "这张图会和消息一起发出去",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Secondary),
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 发图入口。
 *
 * 模型看不了图时不置灰：置灰的图标点不动、也不说为什么，用户只会以为坏了。
 * 这里保持可点，点下去由上层给一句"换一个支持图片的模型"。
 */
@Composable
private fun ImagePickButton(
    enabled: Boolean,
    importing: Boolean,
    supported: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(40.dp)
            .pressScale(interaction, pressedScale = 0.92f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && !importing,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (importing) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.AddPhotoAlternate,
                contentDescription = if (supported) "发一张图片" else "当前模型不支持图片",
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (supported) MemiTextAlpha.Secondary else MemiTextAlpha.Tertiary,
                ),
            )
        }
    }
}

private fun formatVoiceTimer(seconds: Int): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}
