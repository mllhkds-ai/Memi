package com.memi.ui.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 全局动效刻度。
 *
 * 之前动效是"就地写死"的：转场用导航库默认的 700ms 双向淡入淡出，
 * 播报竖条用 380/490/600ms 三个各不相同的 tween，别的场景干脆没有过渡。
 * 同一套界面里出现三四种时间感，切换起来就会显得一顿一顿的。
 *
 * 这里只放三档时长，任何新动效都从这三档里取：
 * - [Page*] 页面级（整屏换内容）
 * - [Content*] 组件级（提示条、输入模式、条目进出）
 * - [Color]/[Indicator] 状态色与指示器位移
 *
 * 两条曲线也都是固定角色：[StandardEasing] 起步快、收尾慢，用来"进入"；
 * [ExitEasing] 一路加速，用来"离开"——离场不该拖尾巴，否则两屏会长时间叠着。
 */
object MemiMotion {

    /** 页面进场。比出场慢一倍，让新内容有时间被看清。 */
    const val PageEnterMillis = 260

    /** 页面出场。够快才能在旧内容糊掉之前让位。 */
    const val PageExitMillis = 130

    /** 组件级进场（提示条展开、输入模式切换）。 */
    const val ContentEnterMillis = 200

    /** 组件级出场。 */
    const val ContentExitMillis = 140

    /** 颜色过渡（动作卡四态、标签选中）。 */
    const val ColorMillis = 220

    /** 指示器位移（分段控件的滑块）。 */
    const val IndicatorMillis = 280

    /**
     * 共享元素式位移（图片展开/收回）的进场时长。
     *
     * 单独一档是因为这类动画有"目标"：它必须落到某个具体位置上，
     * 不像淡出那样可以随便消失。所以两条方向都用 [StandardEasing]，
     * 收尾是减速的——[ExitEasing] 一路加速，用在位移上就是"撞"到终点，
     * 看着像最后跳了一下。
     */
    const val MorphEnterMillis = 260

    /** 共享元素式位移的收回时长。比进场略短，但不能短到看不清落到哪。 */
    const val MorphExitMillis = 220

    /** Material 3 标准缓动：快起慢收。 */
    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 退场缓动：一路加速，走得干脆。 */
    val ExitEasing: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** 页面级进场曲线。 */
    fun <T> enterSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = PageEnterMillis, easing = StandardEasing)

    /** 页面级出场曲线。 */
    fun <T> exitSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = PageExitMillis, easing = ExitEasing)

    /** 组件级进场曲线。 */
    fun <T> contentEnterSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = ContentEnterMillis, easing = StandardEasing)

    /** 组件级出场曲线。 */
    fun <T> contentExitSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = ContentExitMillis, easing = ExitEasing)

    /** 共享元素式位移：进场。 */
    fun <T> morphEnterSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = MorphEnterMillis, easing = StandardEasing)

    /** 共享元素式位移：收回。同样是减速曲线，落得稳。 */
    fun <T> morphExitSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = MorphExitMillis, easing = StandardEasing)
}

/**
 * 按压缩放反馈。
 *
 * 只改 [graphicsLayer] 的缩放，不动尺寸——所以按下抬起不会触发任何测量与布局，
 * 一帧内就能跟手。用在"点下去要有回应"的主操作上（发送键、建议卡）。
 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.94f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        // 用弹簧而不是 tween：按下要"立刻"有反应，抬起回弹带一点点过冲才不呆板。
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 记住最后一次非空值。
 *
 * 给"退出动画期间还要继续渲染内容"的场景用：状态被清空的那一刻，
 * 条目已经进入淡出/收起动画，此时如果直接读 `state.notice` 会拿到 null，
 * 动画就会在空白上跑完——看起来像先消失、再收高度。
 *
 * 写法与 `rememberUpdatedState` 一致：在组合期写入同一个值，不会引起循环重组。
 */
@Composable
fun <T : Any> rememberLastNonNull(value: T?): T? {
    val holder = remember { mutableStateOf(value) }
    if (value != null) holder.value = value
    return holder.value
}
