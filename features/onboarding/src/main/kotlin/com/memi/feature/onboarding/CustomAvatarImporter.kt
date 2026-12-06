package com.memi.feature.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val AVATAR_DIR = "avatars"
private const val MAX_PREVIEW_SIZE = 2048
private const val OUTPUT_SIZE = 512

/**
 * 相册原图可能非常大，先采样成一张最长边不超过 2048 的预览图，交给裁剪页。
 * API 28+ 用 ImageDecoder，可以直接按尺寸解码并处理方向；旧版本回退 BitmapFactory + EXIF。
 */
internal suspend fun decodeCustomAvatar(context: Context, uri: Uri): Bitmap? =
    withContext(Dispatchers.IO) {
        decodeWithImageDecoder(context, uri) ?: decodeWithBitmapFactory(context, uri)
    }

/**
 * 保存裁剪页确认后的方形头像：统一压到 512×512，存进应用私有目录。
 * 只存相对路径，PersonaCore 不感知 Android 的 filesDir。
 */
internal suspend fun saveCustomAvatar(context: Context, cropped: Bitmap): String? =
    withContext(Dispatchers.IO) {
        val square = centerSquare(cropped)
        val scaled = if (square.width == OUTPUT_SIZE) {
            square
        } else {
            Bitmap.createScaledBitmap(square, OUTPUT_SIZE, OUTPUT_SIZE, true)
        }
        try {
            val dir = File(context.filesDir, AVATAR_DIR).apply { mkdirs() }
            val usePng = scaled.hasAlpha()
            val extension = if (usePng) "png" else "jpg"
            val file = File(dir, "avatar_${System.currentTimeMillis()}.$extension")
            FileOutputStream(file).use { output ->
                val format = if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!scaled.compress(format, 88, output)) {
                    file.delete()
                    return@withContext null
                }
            }
            if (!file.isFile || file.length() <= 0L) return@withContext null

            // 新图写成功后再清理旧图：写入中途被取消也不会把原来的头像弄丢。
            dir.listFiles()?.forEach { old -> if (old != file) old.delete() }
            "$AVATAR_DIR/${file.name}"
        } finally {
            if (scaled !== square) scaled.recycle()
            if (square !== cropped) square.recycle()
        }
    }

private fun decodeWithImageDecoder(context: Context, uri: Uri): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
    // ImageDecoder 的引用放在单独类里：API 26/27 不会加载这个类，避免验证期 NoClassDefFoundError。
    return ImageDecoderAvatarDecoder.decode(context, uri)
}

private object ImageDecoderAvatarDecoder {
    fun decode(context: Context, uri: Uri): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            if (width > 0 && height > 0) {
                val longest = maxOf(width, height)
                if (longest > MAX_PREVIEW_SIZE) {
                    val ratio = MAX_PREVIEW_SIZE.toFloat() / longest
                    decoder.setTargetSize(
                        (width * ratio).roundToInt().coerceAtLeast(1),
                        (height * ratio).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()
}

private fun decodeWithBitmapFactory(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / sample > MAX_PREVIEW_SIZE || bounds.outHeight / sample > MAX_PREVIEW_SIZE) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val raw = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: return null

    val orientation = readOrientation(context, uri)
    if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
        return raw
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        else -> return raw
    }
    return runCatching {
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }.getOrNull()?.also {
        if (it !== raw) raw.recycle()
    } ?: raw
}

private fun readOrientation(context: Context, uri: Uri): Int = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    } ?: ExifInterface.ORIENTATION_NORMAL
}.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

private fun centerSquare(bitmap: Bitmap): Bitmap {
    val side = min(bitmap.width, bitmap.height)
    if (side == bitmap.width && side == bitmap.height) return bitmap
    return Bitmap.createBitmap(
        bitmap,
        (bitmap.width - side) / 2,
        (bitmap.height - side) / 2,
        side,
        side,
    )
}
