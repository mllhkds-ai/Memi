package com.memi.feature.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.memi.domain.model.ActionCardPayload
import com.memi.domain.model.ActionCardState
import com.memi.domain.model.CardAction
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 技能触发时递到眼前的那张卡。
 *
 * 为什么不在对话流里画：卡片是"系统动作的回执"，不是她说的话。混在气泡里读起来
 * 像她又说了一句方框话，日子久了还会把真正的对话挤散。现在它只在发生的那一刻浮出来，
 * 用户处理完（或收起）就折成一只信封，飞进「事件」箱。
 *
 * 动画分三段，刻意不共用一条曲线：
 * 1. **进场**：回弹式放大 + 上浮 + 淡入，像一张卡被递到眼前；
 * 2. **折叠**：纵向压扁、淡出，同时在原位弹出一枚小信封——"这张卡变成一封信了"；
 * 3. **投递**：信封沿一条向上的弧线飞到页头「事件」入口，落下时缩小淡出。
 *    走弧线而不是直线，是因为直线看起来像被"拖"过去，弧线才像被"甩"进去。
 */
@Composable
internal fun FloatingActionCard(
    payload: ActionCardPayload,
    enabled: Boolean,
    /** 页头「事件」入口的中心点；拿不到时退化成向上淡出。 */
    target: Offset?,
    onAction: (CardAction) -> Unit,
    onFiled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appear = remember { Animatable(0f) }
    val fold = remember { Animatable(0f) }
    // 信封自己的弹出：和折叠同时跑，看起来才是"卡片变成信封"而不是"卡片没了、信封来了"。
    val pop = remember { Animatable(0f) }
    val fly = remember { Animatable(0f) }
    var selfCenter by remember { mutableStateOf<Offset?>(null) }
    var actedLocally by remember { mutableStateOf(false) }
    var filed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        appear.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                // 比上一版多一点回弹：卡片是"递过来"的，不是"淡进来"的。
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        )
    }

    /*
     * 什么时候自己走：
     * - 用户刚点了确认/取消 → 结果出来停一下，让他看清，再折成信封；
     * - 失败了（比如重试又没成）→ 不走，留在原地等他再点一次；
     * - 没动过的卡（例如刚设好的倒计时）→ 留一会儿，给足取消的机会；
     * - 待确认的卡 → 留更久，但也不会永远挡着；收起后还在事件箱里。
     */
    LaunchedEffect(payload.state, actedLocally) {
        if (filed) return@LaunchedEffect
        val linger = when {
            actedLocally && payload.state == ActionCardState.SUCCESS -> 900L
            actedLocally && payload.state == ActionCardState.CANCELLED -> 600L
            actedLocally && payload.state == ActionCardState.FAILED -> null
            payload.state == ActionCardState.PENDING -> PENDING_LINGER_MS
            else -> IDLE_LINGER_MS
        } ?: return@LaunchedEffect
        delay(linger)
        filed = true
    }

    LaunchedEffect(filed) {
        if (!filed) return@LaunchedEffect
        coroutineScope {
            launch { fold.animateTo(1f, tween(FOLD_MILLIS, easing = FastOutLinearInEasing)) }
            // 信封带一点过冲弹出来："啪"地成形，像真的把纸塞进了信封。
            pop.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
        // 投递也用弹簧：落到图标上会轻轻过冲再回位，比匀速飞出更像"寄到了"。
        fly.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMediumLow,
            ),
        )
        onFiled()
    }

    val shown = appear.value
    val folded = fold.value
    val popped = pop.value
    val flight = fly.value
    // 过冲会让 flight 略大于 1；几何与透明度都要按 0..1 夹住，否则信封会飞出屏幕再回来。
    val travel = flight.coerceIn(0f, 1f)
    val origin = selfCenter
    val delta = if (target != null && origin != null) target - origin else Offset(0f, -360f)
    // 弧线：横向线性，纵向叠一条正弦抬升，最高点约为落点距离的 18%。
    val arc = -minOf(160f, kotlin.math.abs(delta.y) * 0.18f) * sin(PI.toFloat() * travel)
    val envelopeAlpha = popped.coerceIn(0f, 1f) *
        (1f - ((travel - 0.8f) / 0.2f).coerceIn(0f, 1f))
    val envelopeScale = (0.55f + 0.45f * popped.coerceIn(0f, 1f)) * (1f - 0.45f * travel)
    // 信封在空中轻轻侧一下再回正，像被甩出去的一张纸。
    val envelopeRotation = -12f * sin(PI.toFloat() * travel)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { selfCenter = it.boundsInRoot().center }
            .padding(bottom = 6.dp),
    ) {
        ActionCardMessage(
            payload = payload,
            enabled = enabled && !filed,
            onAction = { action ->
                actedLocally = true
                onAction(action)
            },
            onClose = { filed = true },
            modifier = Modifier.graphicsLayer {
                alpha = shown * (1f - folded)
                val base = 0.92f + 0.08f * shown
                scaleX = base * (1f - 0.45f * folded)
                // 纵向压得更狠：视觉上像卡片被"折"成一条，而不是整体缩小。
                scaleY = base * (1f - 0.82f * folded)
                translationY = (1f - shown) * 32.dp.toPx()
            },
        )

        if (envelopeAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        alpha = envelopeAlpha
                        scaleX = envelopeScale
                        scaleY = envelopeScale
                        rotationZ = envelopeRotation
                        translationX = delta.x * travel
                        translationY = delta.y * travel + arc
                    }
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MailOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

private const val PENDING_LINGER_MS = 30_000L
private const val IDLE_LINGER_MS = 12_000L

/** 折叠比投递短得多：先"变成信"，再"寄出去"，是两件事。 */
private const val FOLD_MILLIS = 150
