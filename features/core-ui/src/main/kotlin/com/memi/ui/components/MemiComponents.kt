package com.memi.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memi.domain.model.MemoryLayer
import com.memi.domain.model.Mood
import com.memi.domain.model.PetAvatars
import com.memi.ui.motion.MemiMotion
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlin.math.PI
import kotlin.math.cos

@Composable
fun MemiCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = MemiDimens.CardPadding,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MemiDimens.CardRadius),
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.padding(contentPadding)) {
            content()
        }
    }
}

/**
 * 一级页面的统一页头。
 *
 * 四个页面共用同一套度量（左边距 8/20、上 14、下 10、菜单键 40、标题 headlineMedium）：
 * 之前对话页自己写了一份，菜单键 42、上边距 6、标题 titleLarge，
 * 在四个页面之间来回切的时候，图标和标题会跳一下。
 * 对话页需要头像和"成长阶段"胶囊，就用 [leading] / [titleTrailing] 两个插槽接进来，
 * 而不是再复制一份布局。
 */
@Composable
fun MemiHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onOpenDrawer: (() -> Unit)? = null,
    /** 标题左侧的额外元素，例如对话页的头像。 */
    leading: (@Composable () -> Unit)? = null,
    /** 跟在标题同一行的元素，例如"成长阶段"胶囊。 */
    titleTrailing: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (onOpenDrawer != null) 8.dp else MemiDimens.ScreenGutter,
                end = MemiDimens.ScreenGutter,
                top = 14.dp,
                bottom = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenDrawer != null) {
            // 侧栏是一级导航，不是"钻进来的二级页"，所以这里给菜单而不是返回。
            IconButton(onClick = onOpenDrawer, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "打开侧边栏",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                titleTrailing()
            }
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing()
    }
}

@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    // 标题和右侧胶囊同一行，说明文字独占整行。
    // 之前三者挤在一行，窄屏上胶囊会把说明挤成两行、还把文字切成两段。
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        if (subtitle != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun TagPill(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/**
 * 开关行：标题 + 说明 + Switch。
 * 设置页里有好几处相同结构，抽出来保证行高和间距一致。
 */
@Composable
fun MemiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary)
                },
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

/** 输入框下方的单行说明；isError 时用错误色。 */
@Composable
fun MemiFieldHint(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (isError) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    )
}

@Composable
fun MemoryLayerBadge(layer: MemoryLayer) {
    val accent = memoryLayerColor(layer)
    TagPill(
        text = layer.label,
        containerColor = accent.copy(alpha = 0.14f),
        contentColor = accent,
    )
}

@Composable
fun memoryLayerColor(layer: MemoryLayer): Color = when (layer) {
    MemoryLayer.SHORT_TERM -> MaterialTheme.colorScheme.secondary
    MemoryLayer.SEMANTIC -> MaterialTheme.colorScheme.tertiary
    MemoryLayer.EPISODIC -> Color(0xFF51739B)
    MemoryLayer.RELATIONSHIP -> Color(0xFFB45F7E)
    MemoryLayer.AUTOBIOGRAPHICAL -> Color(0xFF7C61A6)
}

/**
 * 顶部横幅的进出容器。
 *
 * 提示、错误、主动关心这类横幅都挤在页面顶部、把下面的内容往下压。
 * 原来的写法是 `state.notice?.let { ... }`：出现时整段内容瞬间被顶下去，
 * 自动消失时又瞬间弹回来——列表本身没动，但视口里每一行都跳了一次。
 * 这是"生硬"最容易察觉的一类，也是最容易被当成"卡了一下"的一类。
 *
 * 展开/收起都走高度动画，方向从上往下，和它占据的位置一致。
 * 调用方要在状态清空后仍然能渲染内容（见 [com.memi.ui.motion.rememberLastNonNull]），
 * 否则动画会在一片空白上跑完。
 */
@Composable
fun BannerSlot(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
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
        label = "bannerSlot",
    ) {
        content()
    }
}

/**
 * 「她正在想」的三点指示器。
 *
 * 性能注意：相位值只在 [Canvas] 的绘制块里读，所以每帧只重绘 27×6dp 这一小块，
 * 不触发重组、也不触发测量。之前的写法是三个 `Box` 各自 `background(color.copy(alpha = 动画值))`，
 * 也就是每帧重组 3 个节点 + 重新走一遍布局，60fps 下相当于每秒 180 次无谓的组合。
 *
 * 视觉上也修了一处：原来三个点共用同一个动画值、只按索引减一个固定量，
 * 结果是"一起闪"而不是"依次起伏"。现在给相邻点错开 0.18 个周期，才是波浪。
 */
@Composable
fun PhaseIndicator(
    label: String,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "phaseDots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dotPhase",
    )
    val dotColor = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(modifier = Modifier.size(width = 27.dp, height = 6.dp)) {
            val radius = 2.5.dp.toPx()
            val step = 11.dp.toPx()
            val cy = size.height / 2f
            repeat(3) { index ->
                val t = (phase + index * 0.18f) % 1f
                val wave = 0.5f + 0.5f * cos(t * 2f * PI.toFloat())
                drawCircle(
                    color = dotColor.copy(alpha = 0.25f + 0.75f * wave),
                    radius = radius,
                    center = Offset(radius + index * step, cy),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    mood: Mood = Mood.CALM,
    avatarId: String = PetAvatars.DEFAULT_ID,
    customAvatarPath: String? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MemiAvatar(
            size = 88.dp,
            mood = mood,
            avatarId = avatarId,
            customAvatarPath = customAvatarPath,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun LabeledProgress(
    label: String,
    value: Float,
    modifier: Modifier = Modifier,
    valueText: String? = null,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText ?: "${(value * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(value.coerceIn(0f, 1f))
                    .height(7.dp)
                    .background(color, RoundedCornerShape(50)),
            )
        }
    }
}

@Composable
fun SoftDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)),
    )
}

@Composable
fun ValueLine(text: String, accent: Color = MaterialTheme.colorScheme.primary) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(5.dp)
                .background(accent, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Normal,
        )
    }
}
