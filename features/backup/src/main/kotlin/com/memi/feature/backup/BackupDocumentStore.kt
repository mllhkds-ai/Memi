package com.memi.feature.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 系统文件选择器与备份网关之间的中转。
 *
 * 网关只认普通文件路径（domain 层不出现 Android 类型），所以：
 * - 导出：网关先写缓存文件，成功后由这里复制到用户选的位置；
 * - 导入：这里先把内容复制到缓存，再交给网关校验和恢复。
 *
 * SAF 的 Uri 不是文件，不能直接交给 ZipFile；复制一次也让"用户选完就退出"
 * 不再影响正在进行的恢复。
 */
class BackupDocumentStore(private val context: Context) {

    private val ioDir: File
        get() = File(context.cacheDir, IO_DIR).apply { mkdirs() }

    init {
        // 上次进程被杀留下的半截文件，启动时清掉，别一直占缓存。
        try {
            ioDir.listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {
            // 清理失败不影响后续读写。
        }
    }

    fun suggestedFileName(): String =
        "memi-backup-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.zip"

    /** 网关写压缩包用的临时文件；调用方负责用完删除。 */
    fun newTempFile(prefix: String): File =
        File(ioDir, "$prefix-${System.currentTimeMillis()}.zip")

    /** 读取用户选中文件在文件管理器里显示的名字，用于成功提示。 */
    fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    suspend fun copyToTemp(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        try {
            val target = File(ioDir, "import-${System.currentTimeMillis()}.zip")
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    input.copyToLimited(output, MAX_BACKUP_BYTES)
                }
            } ?: false
            if (!copied || !target.isFile || target.length() <= 0L) {
                target.delete()
                Result.failure(IllegalArgumentException("这个文件读不出来"))
            } else {
                Result.success(target)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun copyFromTemp(source: File, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val output = runCatching { context.contentResolver.openOutputStream(uri, "wt") }
                .getOrNull()
                ?: context.contentResolver.openOutputStream(uri)
                ?: return@withContext false
            output.use { stream ->
                source.inputStream().use { input -> input.copyTo(stream) }
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    fun discard(file: File?) {
        try {
            file?.delete()
        } catch (_: Exception) {
            // 临时文件删不掉就交给系统缓存清理。
        }
    }

    private fun InputStream.copyToLimited(output: OutputStream, maxBytes: Long): Boolean {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) return true
            total += read
            if (total > maxBytes) throw IllegalArgumentException("备份文件超过 1GB，无法读取")
            output.write(buffer, 0, read)
        }
    }

    private companion object {
        const val IO_DIR = "backup_io"
        const val BUFFER_BYTES = 16 * 1024
        const val MAX_BACKUP_BYTES = 1024L * 1024 * 1024
    }
}
