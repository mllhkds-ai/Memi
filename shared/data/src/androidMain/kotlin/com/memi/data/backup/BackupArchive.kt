package com.memi.data.backup

import com.memi.domain.backup.BackupManifest
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 备份包的压缩层。
 *
 * 目录结构固定，便于以后单独取出图片或做格式演进：
 * ```
 * manifest.json          概览（人格名、数量、导出时间、格式版本）
 * data.json              全部结构化数据
 * media/avatars/...      自定义头像
 * media/chat_images/...  聊天图片
 * ```
 *
 * 所有写入磁盘的路径都先经过 [BackupPayloadCodec.normalizeMediaRelativePath]，
 * 再校验落在目标目录内。压缩包是外部输入，不能拿 entry 名字直接拼路径。
 */
object BackupArchive {

    const val MANIFEST_ENTRY = "manifest.json"
    const val PAYLOAD_ENTRY = "data.json"
    const val MEDIA_PREFIX = "media/"

    private const val MAX_MANIFEST_BYTES = 256L * 1024
    private const val MAX_PAYLOAD_BYTES = 64L * 1024 * 1024
    private const val MAX_MEDIA_ENTRY_BYTES = 32L * 1024 * 1024
    private const val MAX_MEDIA_TOTAL_BYTES = 512L * 1024 * 1024
    private const val COPY_BUFFER_BYTES = 16 * 1024

    /** 写一个完整的备份包；[media] 的 key 是相对 filesDir 的路径。 */
    fun write(
        target: File,
        manifest: BackupManifest,
        payload: BackupPayload,
        media: Map<String, File>,
    ): Result<Unit> = runCatching {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(BackupPayloadCodec.encodeManifest(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(PAYLOAD_ENTRY))
            zip.write(BackupPayloadCodec.encodePayload(payload).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            media.toSortedMap().forEach { (relativePath, file) ->
                val normalized = requireNotNull(
                    BackupPayloadCodec.normalizeMediaRelativePath(relativePath),
                ) { "备份包含不安全的图片路径：$relativePath" }
                require(file.isFile) { "备份图片不存在：$normalized" }
                zip.putNextEntry(ZipEntry(MEDIA_PREFIX + normalized))
                file.inputStream().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** 只读清单，用于选中文件后的预览，不加载整包数据。 */
    fun readManifest(source: File): Result<BackupManifest> = runCatching {
        require(source.isFile && source.length() > 0L) { "备份文件不存在或为空" }
        ZipFile(source).use { zip -> readManifest(zip) }
    }

    /**
     * 校验并打开备份包。清单和数据都在这里解出来，媒体只记录 entry，
     * 等调用方清完旧数据后再解压，避免解压失败时本地已经被清空。
     */
    fun openForRestore(source: File): Result<RestoreArchive> = runCatching {
        require(source.isFile && source.length() > 0L) { "备份文件不存在或为空" }
        val zip = ZipFile(source)
        try {
            val manifest = readManifest(zip)
            val payload = readPayload(zip)
            val media = collectMediaEntries(zip)
            RestoreArchive(zip, manifest, payload, media)
        } catch (error: Throwable) {
            try {
                zip.close()
            } catch (_: Exception) {
                // 保持原始错误，关闭失败不再覆盖它。
            }
            throw error
        }
    }

    private fun readManifest(zip: ZipFile): BackupManifest {
        val entry = zip.getEntry(MANIFEST_ENTRY)
            ?: throw IllegalArgumentException("这不是 Memi 的备份文件")
        val raw = readEntryText(zip, entry, MAX_MANIFEST_BYTES)
        return BackupPayloadCodec.decodeManifest(raw).getOrThrow()
    }

    private fun readPayload(zip: ZipFile): BackupPayload {
        val entry = zip.getEntry(PAYLOAD_ENTRY)
            ?: throw IllegalArgumentException("备份缺少 data.json，可能没有导出完整")
        val raw = readEntryText(zip, entry, MAX_PAYLOAD_BYTES)
        return BackupPayloadCodec.decodePayload(raw).getOrThrow()
    }

    private fun collectMediaEntries(zip: ZipFile): List<Pair<String, ZipEntry>> {
        val entries = linkedMapOf<String, ZipEntry>()
        val iterator = zip.entries()
        while (iterator.hasMoreElements()) {
            val entry = iterator.nextElement()
            if (entry.isDirectory || !entry.name.startsWith(MEDIA_PREFIX)) continue
            val rawPath = entry.name.removePrefix(MEDIA_PREFIX)
            val normalized = BackupPayloadCodec.normalizeMediaRelativePath(rawPath)
                ?: throw IllegalArgumentException("备份包包含不安全的文件路径")
            entries.putIfAbsent(normalized, entry)
        }
        return entries.map { (path, entry) -> path to entry }
    }

    private fun readEntryText(zip: ZipFile, entry: ZipEntry, maxBytes: Long): String {
        val bytes = ByteArrayOutputStream()
        zip.getInputStream(entry).use { input ->
            copyLimited(input, bytes, maxBytes)
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun copyLimited(input: InputStream, output: OutputStream, maxBytes: Long) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            total += read
            require(total <= maxBytes) { "备份内容过大，可能已损坏" }
            output.write(buffer, 0, read)
        }
    }

    /** 已校验的备份包；[extractMedia] 只往调用方给的空目录里写。 */
    class RestoreArchive internal constructor(
        private val zip: ZipFile,
        val manifest: BackupManifest,
        val payload: BackupPayload,
        private val mediaEntries: List<Pair<String, ZipEntry>>,
    ) : Closeable {

        val mediaPaths: List<String> get() = mediaEntries.map { it.first }

        /** 解压到 [root] 下，保留 `avatars/`、`chat_images/` 两级目录；返回文件数。 */
        fun extractMedia(root: File): Int {
            var totalBytes = 0L
            mediaEntries.forEach { (path, entry) ->
                val target = File(root, path)
                val canonicalRoot = root.canonicalFile
                val canonicalTarget = target.canonicalFile
                require(
                    canonicalTarget.path == canonicalRoot.path ||
                        canonicalTarget.path.startsWith(canonicalRoot.path + File.separator),
                ) { "备份包包含不安全的文件路径" }
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        var entryBytes = 0L
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            totalBytes += read
                            require(entryBytes <= MAX_MEDIA_ENTRY_BYTES) { "备份中的图片过大" }
                            require(totalBytes <= MAX_MEDIA_TOTAL_BYTES) { "备份中的图片总量过大" }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            return mediaEntries.size
        }

        override fun close() {
            zip.close()
        }
    }
}
