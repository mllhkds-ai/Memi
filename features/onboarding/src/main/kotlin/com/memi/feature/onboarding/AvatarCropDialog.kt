package com.memi.feature.onboarding

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 选完相册图后的裁剪页。
 *
 * 先把原图采样成预览图，用户双指缩放/拖动决定保留哪一块；
 * 确认后返回一块方形 Bitmap，由调用方压成 512×512 存盘。
 */
@Composable
internal fun AvatarCropDialog(
    bitmap: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (Bitmap) -> Unit,
) {
    // 预览图只在裁剪页生命周期内有效；关闭后立刻回收，避免反复选图堆积大 Bitmap。
    DisposableEffect(bitmap) {
        onDispose {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF161210),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val cropAction = remember(bitmap) { CropActionHolder() }

                Text(
                    text = "调整头像",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "双指缩放、拖动选择想保留的区域",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.68f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )

                Spacer(Modifier.height(120.dp))

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val side = minOf(maxWidth, maxHeight, 440.dp).coerceAtLeast(80.dp)
                    val viewportPx = with(LocalDensity.current) { side.toPx() }
                    val cropState = remember(bitmap, viewportPx) {
                        AvatarCropState(bitmap = bitmap, viewportPx = viewportPx)
                    }
                    cropAction.state = cropState
                    CropViewport(state = cropState, side = side)
                }

                Spacer(Modifier.height(120.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    ) {
                        Text("取消", color = Color.White.copy(alpha = 0.82f))
                    }
                    Button(
                        onClick = { cropAction.state?.crop()?.let(onConfirm) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text("使用这张")
                    }
                }
            }
        }
    }
}

@Composable
private fun CropViewport(
    state: AvatarCropState,
    side: Dp,
) {
    val image = remember(state.bitmap) { state.bitmap.asImageBitmap() }
    Canvas(
        modifier = Modifier
            .size(side)
            // 先裁圆角再绘制，圆角外侧直接露出对话框底色，不再出现一圈纯黑。
            .clip(RoundedCornerShape(20.dp))
            .pointerInput(state) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    state.transform(centroid = centroid, pan = pan, zoom = zoom)
                }
            },
    ) {
        withTransform({
            translate(
                left = state.viewportPx / 2f + state.offset.x,
                top = state.viewportPx / 2f + state.offset.y,
            )
            scale(state.scale, state.scale, pivot = Offset.Zero)
        }) {
            drawImage(
                image = image,
                topLeft = Offset(-state.bitmap.width / 2f, -state.bitmap.height / 2f),
            )
        }

        drawRoundRect(
            color = Color.White.copy(alpha = 0.82f),
            topLeft = Offset(1f, 1f),
            size = Size(size.width - 2f, size.height - 2f),
            style = Stroke(width = 2.dp.toPx()),
            cornerRadius = CornerRadius(20.dp.toPx())
        )

        drawCircle(
            color = Color.White.copy(alpha = 0.3f),
            radius = size.minDimension / 2f - 2.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

/** 让底部的确认按钮取到当前裁剪状态；状态在中间区域组合时写入。 */
private class CropActionHolder {
    var state: AvatarCropState? = null
}

private class AvatarCropState(
    val bitmap: Bitmap,
    val viewportPx: Float,
) {
    private val minSide = min(bitmap.width, bitmap.height).coerceAtLeast(1)
    val baseScale = viewportPx / minSide.toFloat()
    private val maxScale = baseScale * 4f

    var scale by mutableStateOf(baseScale)
        private set

    var offset by mutableStateOf(Offset.Zero)
        private set

    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val oldScale = scale
        val newScale = (oldScale * zoom).coerceIn(baseScale, maxScale)
        val focus = centroid - Offset(viewportPx / 2f, viewportPx / 2f)
        val ratio = newScale / oldScale
        val candidate = focus - (focus - offset) * ratio + pan
        scale = newScale
        offset = clamp(candidate, newScale)
    }

    fun crop(): Bitmap? {
        val side = (viewportPx / scale).roundToInt().coerceIn(1, minSide)
        val left = (bitmap.width / 2f - side / 2f - offset.x / scale)
            .roundToInt()
            .coerceIn(0, bitmap.width - side)
        val top = (bitmap.height / 2f - side / 2f - offset.y / scale)
            .roundToInt()
            .coerceIn(0, bitmap.height - side)
        return runCatching { Bitmap.createBitmap(bitmap, left, top, side, side) }.getOrNull()
    }

    private fun clamp(candidate: Offset, targetScale: Float): Offset {
        val maxX = ((bitmap.width * targetScale - viewportPx) / 2f).coerceAtLeast(0f)
        val maxY = ((bitmap.height * targetScale - viewportPx) / 2f).coerceAtLeast(0f)
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }
}
