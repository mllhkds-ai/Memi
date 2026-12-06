package com.memi.android.voice

import android.util.Log
import com.memi.domain.speech.TtsCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * 播报音频的磁盘缓存：一段文字 + 一个音色 = 一个文件。
 *
 * 几个决定：
 *
 * **为什么按内容寻址而不是按消息 id**：TTS 是确定性的，同一句话永远合成出同一段音频。
 * 按内容做键，重播同一条能命中，不同消息里重复出现的一句话也能命中；
 * 按消息 id 做键就只能命中前者，而且历史消息一删缓存就成了孤儿。
 *
 * **为什么放 cacheDir**：它本来就是"随时可以被系统清掉"的目录，语义正好。
 * 缓存丢了只是回到"重新请求"，不影响正确性，所以不需要占 filesDir。
 * 自己在里面再做一层容量上限，避免长会话把用户存储吃满。
 *
 * **为什么写完才 rename**：写到一半被系统杀掉会留下半个文件，
 * 下次读出来是一段残缺的 WAV——播放器会当成静音，用户以为坏了。
 * 先写 .tmp 再原子改名，读到的要么是完整文件，要么什么都没有。
 */
class FileTtsCache(
    private val root: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : TtsCache {

    override suspend fun get(text: String, voiceId: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = fileFor(text, voiceId)
        if (!file.isFile) return@withContext null
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            // 空文件或读失败：删掉重来，别让一条坏记录挡住后面所有命中。
            file.delete()
            return@withContext null
        }
        // 触达时间就是 LRU 的"最近使用"。读失败无所谓，淘汰顺序差一点不影响功能。
        file.setLastModified(System.currentTimeMillis())
        bytes
    }

    override suspend fun put(text: String, voiceId: String, wav: ByteArray) {
        if (wav.isEmpty()) return
        withContext(Dispatchers.IO) {
            runCatching {
                root.mkdirs()
                val target = fileFor(text, voiceId)
                if (target.isFile) return@runCatching
                val tmp = File(root, "${target.name}.tmp")
                tmp.writeBytes(wav)
                if (!tmp.renameTo(target)) {
                    // 某些文件系统上 rename 到已存在路径会失败，先删再试一次。
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.delete()
                        return@runCatching
                    }
                }
                trimToSize()
            }.onFailure { Log.w(TAG, "tts cache write failed", it) }
        }
    }

    /** 超出上限就按最久未使用删，直到回到上限以内。 */
    private fun trimToSize() {
        val files = root.listFiles { f -> f.isFile && f.name.endsWith(EXT) } ?: return
        var total = 0L
        files.forEach { total += it.length() }
        if (total <= maxBytes) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= maxBytes) return@forEach
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) total -= size
        }
    }

    private fun fileFor(text: String, voiceId: String): File =
        File(root, "${hash(text, voiceId)}$EXT")

    /**
     * 文件名 = SHA-256(版本 + 音色 + 文字)。
     *
     * 带一个版本前缀是为了将来能整体作废：供应商换了引擎、音色特征变了，
     * 把 [KEY_VERSION] 加一，旧文件自然全部落空并被淘汰，不用写迁移逻辑。
     */
    private fun hash(text: String, voiceId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(KEY_VERSION.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(voiceId.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(text.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val TAG = "MemiTtsCache"
        const val EXT = ".wav"
        const val KEY_VERSION = "v1"

        // 24 kHz / 16-bit / 单声道约 48 KB 每秒，32 MB 能放下约 130 句正常长度的话。
        const val DEFAULT_MAX_BYTES = 32L * 1024 * 1024
    }
}
