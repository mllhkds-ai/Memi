package com.memi.feature.onboarding

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.model.Mood
import com.memi.domain.model.PersonaDraft
import com.memi.domain.model.PersonaPresets
import com.memi.domain.model.PetAvatarOption
import com.memi.domain.model.PetAvatars
import com.memi.domain.model.PetTraits
import com.memi.feature.backup.OnboardingRestoreCard
import com.memi.ui.components.MemiAvatar
import com.memi.ui.components.MemiCard
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.TagPill
import com.memi.ui.motion.MemiMotion
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun OnboardingRoute(
    viewModel: OnboardingViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    OnboardingScreen(
        state = state,
        onNameChange = viewModel::onNameChange,
        onAvatarSelect = viewModel::onAvatarSelect,
        onCustomAvatarSelected = viewModel::onCustomAvatarSelected,
        onPresetSelect = viewModel::onPresetSelect,
        onTraitChange = viewModel::onTraitChange,
        onResetTraits = viewModel::resetTraits,
        onNext = viewModel::next,
        onBack = viewModel::back,
        onSkip = viewModel::skip,
        onFinish = viewModel::finish,
        onDismissError = viewModel::dismissError,
    )
}

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onNameChange: (String) -> Unit,
    onAvatarSelect: (String) -> Unit,
    onCustomAvatarSelected: (String) -> Unit,
    onPresetSelect: (String) -> Unit,
    onTraitChange: (PetTrait, Float) -> Unit,
    onResetTraits: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onFinish: () -> Unit,
    onDismissError: () -> Unit,
) {
    BackHandler(enabled = state.step != OnboardingStep.PET_SETUP) { onBack() }

    val scrollState = rememberScrollState()
    // 每一步的内容长度不同，切换步骤时回到顶部，不要把上一步的滚动位置带过去。
    LaunchedEffect(state.step) {
        scrollState.scrollTo(0)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    0.38f to MaterialTheme.colorScheme.background,
                    1f to MaterialTheme.colorScheme.background,
                ),
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            OnboardingTopBar(state = state, onSkip = onSkip)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(
                            start = MemiDimens.ScreenGutter,
                            end = MemiDimens.ScreenGutter,
                            top = 8.dp,
                            bottom = 24.dp,
                        ),
                ) {
                    /*
                     * 三步之间的切换带方向：下一步从右边进来、上一步从左边进来，
                     * 位移只有 1/12 屏宽——引导流程本来就是线性前进的，
                     * 没有方向的淡入淡出会让人分不清是"往下走了"还是"退回上一页"。
                     *
                     * 尺寸动画显式关掉：这三步内容长短差很多，而外层是 verticalScroll，
                     * 让容器高度逐帧变化等于每帧重新测量一整列卡片，得不偿失；
                     * 何况切换时滚动位置已经回到顶部，高度瞬变根本看不见。
                     */
                    AnimatedContent(
                        targetState = state.step,
                        modifier = Modifier.fillMaxWidth(),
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
                                    ) { width -> direction * width / 12 }
                                ).togetherWith(
                                fadeOut(tween(MemiMotion.ContentExitMillis, easing = MemiMotion.ExitEasing)) +
                                    slideOutHorizontally(
                                        animationSpec = tween(
                                            MemiMotion.ContentExitMillis,
                                            easing = MemiMotion.ExitEasing,
                                        ),
                                    ) { width -> -direction * width / 12 },
                            ).using(SizeTransform(clip = true) { _, _ -> tween(0) })
                        },
                        contentAlignment = Alignment.TopStart,
                        label = "onboardingStep",
                    ) { step ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap),
                        ) {
                            when (step) {
                                OnboardingStep.PET_SETUP -> PetSetupStep(
                                    state = state,
                                    onNameChange = onNameChange,
                                    onAvatarSelect = onAvatarSelect,
                                    onCustomAvatarSelected = onCustomAvatarSelected,
                                    onPresetSelect = onPresetSelect,
                                    onTraitChange = onTraitChange,
                                    onResetTraits = onResetTraits,
                                )

                                OnboardingStep.FEATURES -> OnboardingFeatureStep(
                                    skills = state.skills,
                                    assistantName = state.draft.normalizedName(),
                                )
                                OnboardingStep.PERMISSIONS -> OnboardingPermissionStep(
                                    assistantName = state.draft.normalizedName(),
                                )
                            }
                        }
                    }
                }
            }

            OnboardingFooter(
                state = state,
                onBack = onBack,
                onNext = onNext,
                onFinish = onFinish,
                onDismissError = onDismissError,
            )
        }
    }
}

@Composable
private fun OnboardingTopBar(
    state: OnboardingUiState,
    onSkip: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemiDimens.ScreenGutter, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MemiAvatar(
                size = 38.dp,
                mood = Mood.HAPPY,
                avatarId = state.draft.avatarId,
                customAvatarPath = state.draft.customAvatarPath,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Memi",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "初次见面",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${state.step.ordinal + 1} / ${OnboardingStep.entries.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(2.dp))
            TextButton(
                onClick = onSkip,
                enabled = !state.saving,
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                Text(
                    text = if (state.isLastStep) "稍后再说" else "跳过",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OnboardingStep.entries.forEachIndexed { index, _ ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (index <= state.progress) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun OnboardingFooter(
    state: OnboardingUiState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
    onDismissError: () -> Unit,
) {
    val primaryLabel = when (state.step) {
        OnboardingStep.PET_SETUP -> "下一步"
        OnboardingStep.FEATURES -> "去认识权限"
        OnboardingStep.PERMISSIONS -> "开始陪伴"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 12.dp,
    ) {
        Column {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
            )
            state.error?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MemiDimens.ScreenGutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onDismissError,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("知道了", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MemiDimens.ScreenGutter, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.step != OnboardingStep.PET_SETUP) {
                    OutlinedButton(
                        onClick = onBack,
                        enabled = !state.saving,
                        modifier = Modifier.height(50.dp),
                        shape = RoundedCornerShape(MemiDimens.ControlRadius),
                    ) {
                        Text("上一步", style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Button(
                    onClick = if (state.isLastStep) onFinish else onNext,
                    enabled = !state.saving,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    shape = RoundedCornerShape(MemiDimens.ControlRadius),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    if (state.saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在准备…", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Text(primaryLabel, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
internal fun OnboardingStepHeading(
    eyebrow: String,
    title: String,
    subtitle: String,
) {
    Column {
        Text(
            text = eyebrow,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// 第一步：宠物设定
// ---------------------------------------------------------------------------

@Composable
private fun PetSetupStep(
    state: OnboardingUiState,
    onNameChange: (String) -> Unit,
    onAvatarSelect: (String) -> Unit,
    onCustomAvatarSelected: (String) -> Unit,
    onPresetSelect: (String) -> Unit,
    onTraitChange: (PetTrait, Float) -> Unit,
    onResetTraits: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap)) {
        OnboardingRestoreCard()
        OnboardingStepHeading(
            eyebrow = "第一步 · 起个名字",
            title = "先起一个名字",
            subtitle = "昵称、头像和初始性格决定了你第一眼看到的样子；剩下的，交给相处。",
        )
        PetPreviewCard(draft = state.draft)
        NameCard(
            state = state,
            onNameChange = onNameChange,
        )
        AvatarCard(
            selectedId = state.draft.avatarId,
            customAvatarPath = state.draft.customAvatarPath,
            onAvatarSelect = onAvatarSelect,
            onCustomAvatarSelected = onCustomAvatarSelected,
        )
        PersonalityCard(
            selectedId = state.draft.presetId,
            onPresetSelect = onPresetSelect,
            assistantName = state.draft.name.trim().takeIf { it.isNotEmpty() },
        )
        TraitsCard(
            draft = state.draft,
            onTraitChange = onTraitChange,
            onResetTraits = onResetTraits,
        )
    }
}

@Composable
private fun PetPreviewCard(draft: PersonaDraft) {
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val displayName = draft.name.trim().ifBlank { "还没起名字" }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.72f),
                    ),
                ),
            )
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .background(Color.White.copy(alpha = 0.22f), CircleShape)
                    .padding(4.dp),
            ) {
                MemiAvatar(
                    size = 96.dp,
                    mood = Mood.HAPPY,
                    avatarId = draft.avatarId,
                    customAvatarPath = draft.customAvatarPath,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = displayName,
                style = MaterialTheme.typography.headlineSmall,
                color = onPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${draft.preset.name} · ${draft.preset.tagline}",
                style = MaterialTheme.typography.bodyMedium,
                color = onPrimary.copy(alpha = MemiTextAlpha.Secondary),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TagPill(
                    text = "活泼 ${percent(draft.effectiveTraits.liveliness)}",
                    containerColor = Color.White.copy(alpha = 0.22f),
                    contentColor = onPrimary,
                )
                TagPill(
                    text = "粘人 ${percent(draft.effectiveTraits.clinginess)}",
                    containerColor = Color.White.copy(alpha = 0.22f),
                    contentColor = onPrimary,
                )
                TagPill(
                    text = "傲娇 ${percent(draft.effectiveTraits.tsundere)}",
                    containerColor = Color.White.copy(alpha = 0.22f),
                    contentColor = onPrimary,
                )
            }
        }
    }
}

@Composable
private fun NameCard(
    state: OnboardingUiState,
    onNameChange: (String) -> Unit,
) {
    MemiCard {
        SectionTitle(
            text = "昵称",
            subtitle = "最多 12 个字。对话、记忆和提醒里都会用这个名字。",
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.draft.name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = state.nameError != null,
            placeholder = { Text("比如：阿团、小满、糯米") },
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            supportingText = {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = state.nameError ?: "叫得顺口就好",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.nameError != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${state.draft.name.length}/${PersonaDraft.MAX_NAME_LENGTH}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

private sealed interface AvatarChoice {
    data class Preset(val option: PetAvatarOption) : AvatarChoice

    data object Custom : AvatarChoice
}

@Composable
private fun AvatarCard(
    selectedId: String,
    customAvatarPath: String?,
    onAvatarSelect: (String) -> Unit,
    onCustomAvatarSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingCrop by remember { mutableStateOf<Bitmap?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            importError = null
            val preview = runCatching { decodeCustomAvatar(context, uri) }.getOrNull()
            importing = false
            if (preview != null) {
                pendingCrop = preview
            } else {
                importError = "这张图片读不出来，换一张试试"
            }
        }
    }
    val openPicker = {
        importError = null
        runCatching {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure { importError = "打不开相册，换一种方式再试" }
    }

    MemiCard {
        SectionTitle(
            text = "头像",
            subtitle = "5 套手绘形象，也可以从相册选一张自己的。",
        )
        Spacer(Modifier.height(12.dp))
        val choices: List<AvatarChoice> =
            PetAvatars.all.map { AvatarChoice.Preset(it) } + AvatarChoice.Custom
        choices.chunked(3).forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { choice ->
                    when (choice) {
                        is AvatarChoice.Preset -> AvatarTile(
                            name = choice.option.name,
                            hint = choice.option.hint,
                            selected = choice.option.id == selectedId,
                            onClick = { onAvatarSelect(choice.option.id) },
                            modifier = Modifier.weight(1f),
                        ) {
                            MemiAvatar(
                                size = 56.dp,
                                mood = if (choice.option.id == selectedId) Mood.HAPPY else Mood.CALM,
                                avatarId = choice.option.id,
                            )
                        }

                        AvatarChoice.Custom -> {
                            val customSelected = selectedId == PetAvatars.CUSTOM_ID
                            AvatarTile(
                                name = "自定义",
                                hint = when {
                                    importing -> "处理中…"
                                    customSelected && customAvatarPath != null -> "点击更换"
                                    customAvatarPath != null -> "点击选用"
                                    else -> "从相册选"
                                },
                                selected = customSelected,
                                onClick = {
                                    when {
                                        importing -> Unit
                                        customAvatarPath != null && !customSelected ->
                                            onCustomAvatarSelected(customAvatarPath)

                                        else -> openPicker()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                when {
                                    importing -> CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                    )

                                    customAvatarPath != null -> MemiAvatar(
                                        size = 56.dp,
                                        mood = Mood.HAPPY,
                                        avatarId = PetAvatars.CUSTOM_ID,
                                        customAvatarPath = customAvatarPath,
                                    )

                                    else -> Icon(
                                        imageVector = Icons.Rounded.AddAPhoto,
                                        contentDescription = "从相册选择头像",
                                        modifier = Modifier.size(22.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(3 - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        importError?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "自定义头像会先裁剪，再存成一张 512×512 的图片，只留在这台设备上。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }

    pendingCrop?.let { bitmap ->
        AvatarCropDialog(
            bitmap = bitmap,
            onCancel = { pendingCrop = null },
            onConfirm = { cropped ->
                pendingCrop = null
                scope.launch {
                    importing = true
                    importError = null
                    val path = runCatching { saveCustomAvatar(context, cropped) }.getOrNull()
                    importing = false
                    cropped.recycle()
                    if (path != null) {
                        onCustomAvatarSelected(path)
                    } else {
                        importError = "头像保存失败，再试一次"
                    }
                }
            },
        )
    }
}

@Composable
private fun AvatarTile(
    name: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)
                    },
                    shape = CircleShape,
                )
                .padding(if (selected) 3.dp else 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PersonalityCard(
    selectedId: String,
    onPresetSelect: (String) -> Unit,
    assistantName: String?,
) {
    MemiCard {
        SectionTitle(
            text = "初始性格",
            subtitle = if (assistantName != null) {
                "先选一个底色；长期相处后，${assistantName}会慢慢长成自己的样子。"
            } else {
                "先选一个底色；长期相处后，会慢慢长成自己的样子。"
            },
        )
        Spacer(Modifier.height(10.dp))
        PersonaPresets.all.forEachIndexed { index, preset ->
            val selected = preset.id == selectedId
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onPresetSelect(preset.id) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = MemiTint.Container)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)
                    },
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { onPresetSelect(preset.id) },
                    )
                    Spacer(Modifier.width(2.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${preset.name} · ${preset.tagline}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = preset.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (index < PersonaPresets.all.lastIndex) {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun TraitsCard(
    draft: PersonaDraft,
    onTraitChange: (PetTrait, Float) -> Unit,
    onResetTraits: () -> Unit,
) {
    val assistantName = draft.name.trim().takeIf { it.isNotEmpty() }
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(
                text = if (assistantName != null) "${assistantName}的小脾气" else "小脾气",
                subtitle = if (assistantName != null) {
                    "会直接影响${assistantName}的说话方式"
                } else {
                    "会直接影响说话方式"
                },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onResetTraits) {
                Text("恢复预设", style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(4.dp))
        PetTrait.entries.forEach { trait ->
            TraitSlider(
                trait = trait,
                value = traitValue(draft.effectiveTraits, trait),
                onValueChange = { onTraitChange(trait, it) },
            )
        }
    }
}

@Composable
private fun TraitSlider(
    trait: PetTrait,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = trait.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = trait.hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = percent(value),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 同 settings：Material3 1.5 起改用 SliderState 重载。
        val sliderState = remember { SliderState(value = value, steps = 0, trackRange = 0f..1f) }
        LaunchedEffect(value) {
            if (sliderState.value != value) sliderState.value = value
        }
        Slider(
            state = sliderState,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun traitValue(traits: PetTraits, trait: PetTrait): Float = when (trait) {
    PetTrait.LIVELINESS -> traits.liveliness
    PetTrait.CLINGINESS -> traits.clinginess
    PetTrait.TSUNDERE -> traits.tsundere
    PetTrait.CURIOSITY -> traits.curiosity
    PetTrait.PROTECTIVENESS -> traits.protectiveness
}

private fun percent(value: Float): String = "${(value.coerceIn(0f, 1f) * 100).roundToInt()}%"
