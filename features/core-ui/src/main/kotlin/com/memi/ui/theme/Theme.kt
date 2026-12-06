package com.memi.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 配色说明（2026-12-03 调整）
 *
 * 上一版的问题不是色相，而是「层次没拉开」：
 *   background #FBF6EF 与 surface #FFFCF7 的明度只差 ~2%，
 *   卡片只能靠一根 55% 透明的描边撑住，整页看上去发灰、发空。
 * 这一版做三件事：
 *   1. 把背景压深半档、卡片提到接近纯白，让「页面 → 卡片 → 卡片内区块」有三级台阶；
 *   2. 主色加深到白字可达 AA（4.5:1）的珊瑚陶土色，聊天气泡里的正文不再发飘；
 *   3. onSurfaceVariant 保持中性暖灰，正文副标题一律不再叠低透明度。
 *
 * surfaceContainer* 必须一起给出：Material3 1.3 的对话框、菜单、底部弹层用的是
 * surfaceContainerHigh 这一档。只覆盖 surface 的话，它们会回落到 M3 默认的
 * 冷紫色（#ECE6F0），在奶油色页面上非常突兀。
 */

val MemiCoral = Color(0xFFBE5439)
val MemiSage = Color(0xFF5E7F6C)
val MemiHoney = Color(0xFFB0812F)
val MemiCream = Color(0xFFF6F0E6)
val MemiInk = Color(0xFF342C25)
val MemiPaper = Color(0xFFFFFCF7)

private val LightColors = lightColorScheme(
    primary = MemiCoral,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDED2),
    onPrimaryContainer = Color(0xFF3D1004),
    secondary = MemiSage,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDEBE2),
    onSecondaryContainer = Color(0xFF1C2E23),
    tertiary = MemiHoney,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF7E6C4),
    onTertiaryContainer = Color(0xFF3A2605),
    background = MemiCream,
    onBackground = MemiInk,
    surface = MemiPaper,
    onSurface = MemiInk,
    surfaceVariant = Color(0xFFEDE2D3),
    onSurfaceVariant = Color(0xFF6F6357),
    surfaceTint = MemiCoral,
    surfaceDim = Color(0xFFE3D9CB),
    surfaceBright = Color(0xFFFFFDFA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFDF8F1),
    surfaceContainer = Color(0xFFF9F2E9),
    surfaceContainerHigh = Color(0xFFF3EBDD),
    surfaceContainerHighest = Color(0xFFEDE2D3),
    outline = Color(0xFFC9B8A5),
    outlineVariant = Color(0xFFE3D6C6),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF09A82),
    onPrimary = Color(0xFF44190D),
    primaryContainer = Color(0xFF5C2A1C),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = Color(0xFFA8C5B4),
    onSecondary = Color(0xFF173227),
    secondaryContainer = Color(0xFF2D463A),
    onSecondaryContainer = Color(0xFFD6E8DD),
    tertiary = Color(0xFFE3BE79),
    onTertiary = Color(0xFF412D05),
    tertiaryContainer = Color(0xFF5B4212),
    onTertiaryContainer = Color(0xFFFFE9BD),
    background = Color(0xFF16120F),
    onBackground = Color(0xFFF3E9DE),
    surface = Color(0xFF221D19),
    onSurface = Color(0xFFF3E9DE),
    surfaceVariant = Color(0xFF322A23),
    onSurfaceVariant = Color(0xFFC4B4A3),
    surfaceTint = Color(0xFFF09A82),
    surfaceDim = Color(0xFF16120F),
    surfaceBright = Color(0xFF3A332C),
    surfaceContainerLowest = Color(0xFF110E0B),
    surfaceContainerLow = Color(0xFF1D1814),
    surfaceContainer = Color(0xFF221D19),
    surfaceContainerHigh = Color(0xFF2C251F),
    surfaceContainerHighest = Color(0xFF372F27),
    outline = Color(0xFF6E6053),
    outlineVariant = Color(0xFF443931),
    error = Color(0xFFF2B8B5),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

private val MemiTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.25.sp,
    ),
)

private val MemiShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun MemiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = MemiTypography,
        shapes = MemiShapes,
        content = content,
    )
}
