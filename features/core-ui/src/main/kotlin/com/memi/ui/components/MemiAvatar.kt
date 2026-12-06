package com.memi.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.memi.domain.model.Mood
import com.memi.domain.model.PetAvatars
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class EarStyle { CAT, BEAR, BUNNY }

/**
 * 一个头像预设的视觉参数。
 *
 * 表情仍然由 [Mood] 驱动；这里只负责"她长什么样"：
 * 耳朵形状、主色、脸颊渐变和腮红。颜色写死而不是跟主题走，
 * 这样同一个头像在深浅色模式下都是同一只宠物。
 */
private data class AvatarLook(
    val earStyle: EarStyle,
    val primary: Color,
    val accent: Color,
    val faceTop: Color,
    val faceBottom: Color,
    val blush: Color,
)

private val CookieLook = AvatarLook(
    earStyle = EarStyle.CAT,
    primary = Color(0xFFBE5439),
    accent = Color(0xFFE9B57F),
    faceTop = Color(0xFFFFF7EA),
    faceBottom = Color(0xFFFFE7CD),
    blush = Color(0xFFF2967F),
)

private fun avatarLook(avatarId: String): AvatarLook = when (PetAvatars.byId(avatarId).id) {
    "peach" -> AvatarLook(
        earStyle = EarStyle.BEAR,
        primary = Color(0xFFD97863),
        accent = Color(0xFFF2B6A6),
        faceTop = Color(0xFFFFF3EC),
        faceBottom = Color(0xFFFFDECD),
        blush = Color(0xFFEE9D9D),
    )

    "mint" -> AvatarLook(
        earStyle = EarStyle.BUNNY,
        primary = Color(0xFF5E7F6C),
        accent = Color(0xFFA8C5B4),
        faceTop = Color(0xFFF8FAF0),
        faceBottom = Color(0xFFE4EFD8),
        blush = Color(0xFFE9A6A0),
    )

    "caramel" -> AvatarLook(
        earStyle = EarStyle.BEAR,
        primary = Color(0xFF8A6136),
        accent = Color(0xFFD2A979),
        faceTop = Color(0xFFFFF6E6),
        faceBottom = Color(0xFFF3DCBA),
        blush = Color(0xFFE39C83),
    )

    "soda" -> AvatarLook(
        earStyle = EarStyle.BUNNY,
        primary = Color(0xFF4E7396),
        accent = Color(0xFFA9C6DD),
        faceTop = Color(0xFFF5FAFF),
        faceBottom = Color(0xFFDFEDF8),
        blush = Color(0xFFE8A6A6),
    )

    else -> CookieLook
}

/**
 * 手绘头像：圆脸 + 随心情变化的表情，按 [avatarId] 切换配色与耳型。
 * 用 Canvas 绘制，避免引入图片资源，也能直接响应深浅色主题。
 */
@Composable
fun MemiAvatar(
    modifier: Modifier = Modifier,
    mood: Mood = Mood.CALM,
    size: Dp = 48.dp,
    avatarId: String = PetAvatars.DEFAULT_ID,
    customAvatarPath: String? = null,
) {
    val context = LocalContext.current
    val path = customAvatarPath
    val customImage by produceState<ImageBitmap?>(
        initialValue = null,
        avatarId,
        path,
    ) {
        value = if (avatarId == PetAvatars.CUSTOM_ID && path != null) {
            withContext(Dispatchers.IO) {
                CustomAvatarBitmapCache.load(File(context.filesDir, path))
            }
        } else {
            null
        }
    }
    val image = customImage
    if (image != null) {
        // 相册头像直接铺满圆形，不再叠加手绘脸。
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape),
        )
        return
    }

    val look = avatarLook(avatarId)
    val ink = Color(0xFF4A3C32)

    Canvas(modifier.size(size)) {
        val s = min(this.size.width, this.size.height)
        val cx = s / 2f
        val cy = s * 0.57f
        val headRadius = s * 0.35f

        drawCircle(
            color = look.primary.copy(alpha = 0.08f),
            radius = s * 0.5f,
            center = Offset(cx, s * 0.52f),
        )

        when (look.earStyle) {
            EarStyle.CAT -> {
                val earHeight = s * 0.26f
                val leftEar = Path().apply {
                    moveTo(cx - headRadius * 0.62f, cy - headRadius * 0.72f)
                    lineTo(cx - headRadius * 0.86f, cy - headRadius * 0.72f - earHeight * 0.72f)
                    lineTo(cx - headRadius * 0.18f, cy - headRadius * 0.98f)
                    close()
                }
                val rightEar = Path().apply {
                    moveTo(cx + headRadius * 0.62f, cy - headRadius * 0.72f)
                    lineTo(cx + headRadius * 0.86f, cy - headRadius * 0.72f - earHeight * 0.72f)
                    lineTo(cx + headRadius * 0.18f, cy - headRadius * 0.98f)
                    close()
                }
                drawPath(leftEar, color = look.primary.copy(alpha = 0.9f))
                drawPath(rightEar, color = look.primary.copy(alpha = 0.9f))
                drawCircle(
                    color = look.accent.copy(alpha = 0.6f),
                    radius = headRadius * 0.09f,
                    center = Offset(cx - headRadius * 0.68f, cy - headRadius * 0.9f),
                )
                drawCircle(
                    color = look.accent.copy(alpha = 0.6f),
                    radius = headRadius * 0.09f,
                    center = Offset(cx + headRadius * 0.68f, cy - headRadius * 0.9f),
                )
            }

            EarStyle.BEAR -> {
                val earRadius = headRadius * 0.28f
                for (sign in listOf(-1f, 1f)) {
                    val earCenter = Offset(
                        x = cx + sign * headRadius * 0.64f,
                        y = cy - headRadius * 0.76f,
                    )
                    drawCircle(look.primary.copy(alpha = 0.9f), radius = earRadius, center = earCenter)
                    drawCircle(
                        look.accent.copy(alpha = 0.68f),
                        radius = earRadius * 0.52f,
                        center = earCenter,
                    )
                }
            }

            EarStyle.BUNNY -> {
                val earWidth = headRadius * 0.4f
                val earHeight = headRadius * 1.1f
                for (sign in listOf(-1f, 1f)) {
                    rotate(degrees = sign * 9f, pivot = Offset(cx, cy)) {
                        val topLeft = Offset(
                            x = cx + sign * headRadius * 0.4f - earWidth / 2f,
                            y = cy - headRadius * 1.58f,
                        )
                        drawOval(
                            color = look.primary.copy(alpha = 0.9f),
                            topLeft = topLeft,
                            size = Size(earWidth, earHeight),
                        )
                        drawOval(
                            color = look.accent.copy(alpha = 0.62f),
                            topLeft = Offset(
                                x = topLeft.x + earWidth * 0.22f,
                                y = topLeft.y + earHeight * 0.13f,
                            ),
                            size = Size(earWidth * 0.56f, earHeight * 0.7f),
                        )
                    }
                }
            }
        }

        drawCircle(
            brush = Brush.verticalGradient(colors = listOf(look.faceTop, look.faceBottom)),
            radius = headRadius,
            center = Offset(cx, cy),
        )
        drawCircle(
            color = look.primary.copy(alpha = 0.28f),
            radius = headRadius,
            center = Offset(cx, cy),
            style = Stroke(width = s * 0.018f),
        )

        val eyeY = cy - headRadius * 0.05f
        val eyeDx = headRadius * 0.4f
        val eyeRadius = s * 0.024f
        val closedEye = mood == Mood.HAPPY || mood == Mood.EXCITED
        val sleeping = mood == Mood.SLEEPY
        val sulky = mood == Mood.SULKY

        for (sign in listOf(-1f, 1f)) {
            val eyeX = cx + sign * eyeDx
            when {
                sleeping -> drawLine(
                    color = ink,
                    start = Offset(eyeX - eyeRadius * 1.2f, eyeY),
                    end = Offset(eyeX + eyeRadius * 1.2f, eyeY),
                    strokeWidth = s * 0.022f,
                    cap = StrokeCap.Round,
                )

                closedEye -> drawArc(
                    color = ink,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(eyeX - eyeRadius * 1.4f, eyeY - eyeRadius),
                    size = Size(eyeRadius * 2.8f, eyeRadius * 2f),
                    style = Stroke(width = s * 0.022f, cap = StrokeCap.Round),
                )

                sulky -> drawLine(
                    color = ink,
                    start = Offset(eyeX - eyeRadius * 1.1f, eyeY - eyeRadius * 0.35f),
                    end = Offset(eyeX + eyeRadius * 1.1f, eyeY),
                    strokeWidth = s * 0.022f,
                    cap = StrokeCap.Round,
                )

                else -> {
                    drawCircle(color = ink, radius = eyeRadius, center = Offset(eyeX, eyeY))
                    drawCircle(
                        color = Color.White.copy(alpha = 0.85f),
                        radius = eyeRadius * 0.38f,
                        center = Offset(eyeX - eyeRadius * 0.3f, eyeY - eyeRadius * 0.35f),
                    )
                }
            }
        }

        if (mood == Mood.CONCERNED) {
            for (sign in listOf(-1f, 1f)) {
                drawLine(
                    color = ink.copy(alpha = 0.55f),
                    start = Offset(cx + sign * eyeDx - s * 0.03f, eyeY - headRadius * 0.22f),
                    end = Offset(cx + sign * eyeDx + s * 0.03f, eyeY - headRadius * 0.28f),
                    strokeWidth = s * 0.014f,
                    cap = StrokeCap.Round,
                )
            }
        }

        drawCircle(
            color = look.blush.copy(alpha = 0.5f),
            radius = headRadius * 0.16f,
            center = Offset(cx - headRadius * 0.58f, cy + headRadius * 0.2f),
        )
        drawCircle(
            color = look.blush.copy(alpha = 0.5f),
            radius = headRadius * 0.16f,
            center = Offset(cx + headRadius * 0.58f, cy + headRadius * 0.2f),
        )

        val mouthY = cy + headRadius * 0.32f
        when (mood) {
            Mood.HAPPY, Mood.EXCITED -> drawArc(
                color = ink,
                startAngle = 10f,
                sweepAngle = 160f,
                useCenter = false,
                topLeft = Offset(cx - headRadius * 0.16f, mouthY - headRadius * 0.08f),
                size = Size(headRadius * 0.32f, headRadius * 0.22f),
                style = Stroke(width = s * 0.02f, cap = StrokeCap.Round),
            )

            Mood.CONCERNED -> drawLine(
                color = ink.copy(alpha = 0.8f),
                start = Offset(cx - headRadius * 0.1f, mouthY),
                end = Offset(cx + headRadius * 0.1f, mouthY),
                strokeWidth = s * 0.018f,
                cap = StrokeCap.Round,
            )

            Mood.SULKY -> drawCircle(
                color = ink.copy(alpha = 0.75f),
                radius = s * 0.014f,
                center = Offset(cx, mouthY),
            )

            Mood.SLEEPY -> {
                drawLine(
                    color = ink.copy(alpha = 0.7f),
                    start = Offset(cx - headRadius * 0.08f, mouthY),
                    end = Offset(cx + headRadius * 0.08f, mouthY),
                    strokeWidth = s * 0.016f,
                    cap = StrokeCap.Round,
                )
            }

            else -> drawArc(
                color = ink,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(cx - headRadius * 0.12f, mouthY - headRadius * 0.06f),
                size = Size(headRadius * 0.24f, headRadius * 0.16f),
                style = Stroke(width = s * 0.018f, cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * 自定义头像只有一个，按绝对路径做一层内存缓存。
 * 聊天页里每条消息都有小头像；没有缓存时会对同一个文件重复解码几十次。
 */
private object CustomAvatarBitmapCache {
    private const val MAX_DECODE_SIZE = 512

    private var cachedPath: String? = null
    private var cachedImage: ImageBitmap? = null

    @Synchronized
    fun load(file: File): ImageBitmap? {
        val key = file.absolutePath
        if (key == cachedPath) return cachedImage
        val decoded = decode(file)
        cachedPath = key
        cachedImage = decoded
        return decoded
    }

    private fun decode(file: File): ImageBitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > MAX_DECODE_SIZE || bounds.outHeight / sample > MAX_DECODE_SIZE) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
    }
}
