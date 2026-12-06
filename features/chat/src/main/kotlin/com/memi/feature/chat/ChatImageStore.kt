package com.memi.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.OutgoingImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/** 消息里存的是相对 filesDir 的路径；读的地方统一走这里，别各自拼。 */
fun chatImageFile(filesDir: File, path: String): File =
    if (path.startsWith("/")) File(path) else File(filesDir, path)

/**
 * 聊天图片的落盘与编码。
 *
 * 一次 import 同时产出两样东西：落库用的相对路径，和发给模型用的 data URL。
 * 原图动辄 4000px / 5MB，直接 base64 塞进请求既慢又容易超限。
 *
 * 两份编码，各管各的：
 * - 落盘那份按 [DISPLAY_SIDE] 压，留着自己看（气泡里的缩略图、点开的大图）；
 * - 发出去那份按 [UPLOAD_SIDE] 压，再压到 [UPLOAD_BUDGET_BYTES] 以内。
 * 视觉模型内部本来就按 512～768 切块，发 1024 只是白花 token 和上行流量——
 * 上行流量正是"图发出去半天没反应"的主要成本。
 *
 * 重新编码还有一个副作用是想要的：Bitmap 里没有 EXIF，
 * 定位、机型、拍摄时间这些信息不会跟着图一起发出去。方向在解码时已经摆正了。
 */
class ChatImageStore(private val context: Context) {

    suspend fun importImage(uri: Uri): OutgoingImage? = withContext(Dispatchers.IO) {
        val decoded = decodeScaled(uri) ?: return@withContext null
        var display: Bitmap? = null
        var upload: Bitmap? = null
        try {
            val target = scaleToLongestSide(decoded, DISPLAY_SIDE).also {
                if (it !== decoded) display = it
            }
            val relativePath = writeJpeg(target) ?: return@withContext null
            val payload = scaleToLongestSide(target, UPLOAD_SIDE).also {
                if (it !== target) upload = it
            }
            val bytes = encodeUnderBudget(payload) ?: return@withContext null
            OutgoingImage(
                block = MessageBlock.Image(
                    path = relativePath,
                    width = target.width,
                    height = target.height,
                    mime = "image/jpeg",
                ),
                dataUrl = OutgoingImage.dataUrlOf(
                    Base64.encodeToString(bytes, Base64.NO_WRAP),
                ),
            )
        } finally {
            upload?.recycle()
            display?.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /**
     * 压到 [UPLOAD_BUDGET_BYTES] 以内。
     *
     * 先降质量；质量降到底还超标，再降尺寸——噪点多的照片光降质量是压不动的。
     * 每一轮都从同一张原图重新编码，不在上一轮的结果上反复压，免得一层层糊掉。
     */
    private fun encodeUnderBudget(bitmap: Bitmap): ByteArray? {
        var quality = START_QUALITY
        var scale = 1f
        var smallest: ByteArray? = null
        repeat(MAX_ATTEMPTS) {
            val frame = if (scale >= 1f) {
                bitmap
            } else {
                val side = (maxOf(bitmap.width, bitmap.height) * scale)
                    .roundToInt()
                    .coerceAtLeast(MIN_UPLOAD_SIDE)
                scaleToLongestSide(bitmap, side)
            }
            val out = ByteArrayOutputStream()
            val ok = frame.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (frame !== bitmap) frame.recycle()
            if (!ok) return smallest
            val bytes = out.toByteArray()
            smallest = bytes
            if (bytes.size <= UPLOAD_BUDGET_BYTES) return bytes
            if (quality > MIN_QUALITY) {
                quality = (quality - 10).coerceAtLeast(MIN_QUALITY)
            } else {
                scale *= SCALE_STEP
            }
        }
        return smallest
    }

    /** 相对路径 → 真实文件；老数据里可能已经是绝对路径，两种都认。 */
    fun fileFor(path: String): File = chatImageFile(context.filesDir, path)

    private fun dir(): File = File(context.filesDir, IMAGE_DIR).apply { mkdirs() }

    private fun writeJpeg(bitmap: Bitmap): String? {
        val file = File(dir(), "chat_${System.currentTimeMillis()}_${(0..999).random()}.jpg")
        val written = runCatching {
            FileOutputStream(file).use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
        }.getOrDefault(false)
        if (!written || !file.isFile || file.length() <= 0L) {
            file.delete()
            return null
        }
        return "$IMAGE_DIR/${file.name}"
    }

    /** API 28+ 走 ImageDecoder，能直接按目标尺寸解码并处理方向。 */
    private fun decodeScaled(uri: Uri): Bitmap? =
        decodeWithImageDecoder(uri) ?: decodeWithBitmapFactory(uri)

    private fun decodeWithImageDecoder(uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                if (width > 0 && height > 0) {
                    val longest = maxOf(width, height)
                    if (longest > DISPLAY_SIDE) {
                        val ratio = DISPLAY_SIDE.toFloat() / longest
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

    private fun decodeWithBitmapFactory(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > DISPLAY_SIDE || bounds.outHeight / sample > DISPLAY_SIDE) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null

        return runCatching { applyOrientation(raw, readOrientation(uri)) }.getOrDefault(raw)
    }

    /** 采样只能按 2 的幂降，最后再精确缩一次到长边上限。 */
    private fun scaleToLongestSide(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / longest
        val width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun applyOrientation(raw: Bitmap, orientation: Int): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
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
        }.getOrNull() ?: raw
    }

    private fun readOrientation(uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private companion object {
        const val IMAGE_DIR = "chat_images"

        /** 落盘长边：气泡里看得清、点开也不糊，同时不至于把手机塞满。 */
        const val DISPLAY_SIDE = 1024

        /** 发出去的长边。视觉模型按 512～768 切块，再大只是白花 token。 */
        const val UPLOAD_SIDE = 768

        /** 发出去的体积上限。超了就继续压，宁可糊一点也不让用户干等上行。 */
        const val UPLOAD_BUDGET_BYTES = 180 * 1024

        /** 尺寸压缩的兜底下限：再小就真的看不出是什么了。 */
        const val MIN_UPLOAD_SIDE = 384

        const val START_QUALITY = 80
        const val MIN_QUALITY = 45
        const val SCALE_STEP = 0.82f

        /** 最多试几轮。质量 80→45 四档，之后每轮再缩一次尺寸。 */
        const val MAX_ATTEMPTS = 8

        /** 落盘质量：这是给自己看的，不参与上传预算。 */
        const val JPEG_QUALITY = 82
    }
}
