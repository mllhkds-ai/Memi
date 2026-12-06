package com.memi.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 统一的间距刻度。
 *
 * 之前各页面各自写死 16 / 20 / 14 / 12，宽屏上左右留白能看出明显差异；
 * 这里把「页面边距」「区块间距」「卡片内边距」「控件圆角」收敛成一组常量，
 * 新页面只从这组值里取，避免再次漂移。
 */
object MemiDimens {

    /** 页面左右边距；所有一级内容都对齐到这条线。 */
    val ScreenGutter = 20.dp

    /** 卡片与卡片之间的间距。 */
    val SectionGap = 14.dp

    /** 同一张卡片内部、相邻控件之间的间距。 */
    val ItemGap = 10.dp

    /** 卡片内边距。 */
    val CardPadding = 18.dp

    /** 卡片等大圆角容器的圆角。 */
    val CardRadius = 24.dp

    /** 输入框、按钮等控件的圆角。 */
    val ControlRadius = 16.dp

    /** 页面内容最大宽度；再宽就会显得空旷。 */
    val ContentMaxWidth = 960.dp

    /** 超过这个宽度改用常驻导航栏 + 双栏内容，不再是抽屉 + 单栏。 */
    val NavigationRailThreshold = 840.dp

    /** 常驻导航栏宽度。80dp 太窄，图标和文字挤在一起；112dp 才像一条"房间走廊"。 */
    val NavigationRailWidth = 112.dp

    /** 内容切双栏的阈值（记忆、人格、设置共用）。 */
    val TwoColumnThreshold = 840.dp

    /** 聊天气泡的最大宽度；宽屏时还会按可用宽度收缩。 */
    val BubbleMaxWidth = 520.dp

    /** 底部悬浮操作条占用的高度，列表需要预留这么多底部留白。 */
    val ActionBarClearance = 104.dp
}

/**
 * 文字次要程度只允许这两档，替代过去 0.55 / 0.6 / 0.65 / 0.7 / 0.8 混用。
 * 叠在 onSurfaceVariant 上仍然保持 3:1 以上的对比度。
 */
object MemiTextAlpha {
    /** 辅助说明、时间戳等。 */
    const val Secondary = 0.9f

    /** 极弱提示，例如「整理于…」。 */
    const val Tertiary = 0.78f
}

/** 浅色容器的统一透明度，避免同一角色在不同页面深浅不一。 */
object MemiTint {
    /** 分段控件、滑轨这类最浅的底。 */
    const val Track = 0.45f

    /** 卡片内的浅色区块，例如统计卡、输入框底色。 */
    const val Container = 0.55f

    /** 标签、胶囊。 */
    const val Chip = 0.72f

    /** 描边、分割线。 */
    const val Outline = 0.6f
}
