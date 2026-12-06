package com.memi.data.diagnostics

import com.memi.domain.diagnostics.DiagnosticEntry
import com.memi.domain.diagnostics.DiagnosticLevel
import com.memi.domain.diagnostics.DiagnosticsStore
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * 诊断日志的本地实现。
 *
 * - JSONL 追加写，按大小轮转（默认 2MB × 3）；
 * - 崩溃单独写 `crash.json`，下次启动仍能读到，方便"上次异常退出"提示；
 * - 所有 IO 都吞异常：诊断自己不能把 App 弄崩。
 *
 * 日志量很小（每轮对话几条），同步写足够；换异步队列反而会让崩溃前最后
 * 几条日志丢掉。
 */
class FileDiagnosticsStore(
    private val root: File,
    private val maxFileBytes: Long = 2L * 1024 * 1024,
    private val maxFiles: Int = 3,
    private val maxMemoryEntries: Int = 500,
) : DiagnosticsStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    override val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    private val _crash = MutableStateFlow<DiagnosticEntry?>(null)
    override val crash: StateFlow<DiagnosticEntry?> = _crash.asStateFlow()

    private val currentFile: File
        get() = File(root, CURRENT_NAME)

    private val crashFile: File
        get() = File(root, CRASH_NAME)

    init {
        try {
            root.mkdirs()
        } catch (_: Exception) {
            // 诊断目录创建失败时后续写入会自行忽略。
        }
    }

    override fun append(entry: DiagnosticEntry) {
        synchronized(lock) {
            appendLocked(entry)
        }
    }

    override fun recordCrash(entry: DiagnosticEntry) {
        synchronized(lock) {
            try {
                crashFile.writeText(json.encodeToString(DiagnosticEntry.serializer(), entry))
            } catch (_: Exception) {
                // 崩溃已经发生，写不下也不能再抛。
            }
            appendLocked(entry)
        }
        _crash.value = entry
    }

    private fun appendLocked(entry: DiagnosticEntry) {
        _entries.value = (listOf(entry) + _entries.value.filterNot { it.id == entry.id })
            .take(maxMemoryEntries)
        try {
            root.mkdirs()
            val line = json.encodeToString(DiagnosticEntry.serializer(), entry) + "\n"
            if (currentFile.length() + line.toByteArray(Charsets.UTF_8).size > maxFileBytes) {
                rotate()
            }
            currentFile.appendText(line, Charsets.UTF_8)
        } catch (_: Exception) {
            // 诊断日志不能反过来影响业务。
        }
    }

    private fun rotate() {
        if (maxFiles <= 1) {
            currentFile.delete()
            return
        }
        File(root, "$NAME.${maxFiles - 1}.log").delete()
        for (index in (maxFiles - 2) downTo 1) {
            val from = File(root, "$NAME.$index.log")
            if (from.exists()) {
                from.renameTo(File(root, "$NAME.${index + 1}.log"))
            }
        }
        if (currentFile.exists()) {
            currentFile.renameTo(File(root, "$NAME.1.log"))
        }
    }

    override suspend fun loadPersisted() {
        synchronized(lock) {
            val loaded = readAllLocked().takeLast(maxMemoryEntries)
            _entries.value = loaded
            _crash.value = runCatching { readCrashLocked() }.getOrNull()
        }
    }

    override suspend fun clear() {
        synchronized(lock) {
            try {
                root.listFiles()?.forEach { it.delete() }
            } catch (_: Exception) {
                // 删不掉的旧日志下次启动还能读，不影响清空内存视图。
            }
            _entries.value = emptyList()
            _crash.value = null
        }
    }

    override suspend fun consumeCrash() {
        synchronized(lock) {
            try {
                crashFile.delete()
            } catch (_: Exception) {
                // 记录已从内存移除，文件残留下次再清。
            }
            _crash.value = null
        }
    }

    override suspend fun exportJsonl(): String = synchronized(lock) {
        readAllLocked().joinToString("") { entry ->
            json.encodeToString(DiagnosticEntry.serializer(), entry) + "\n"
        }
    }

    private fun readAllLocked(): List<DiagnosticEntry> {
        val files = buildList {
            add(currentFile)
            for (index in 1 until maxFiles) add(File(root, "$NAME.$index.log"))
        }
        return files
            .filter { it.isFile }
            .flatMap { file ->
                runCatching {
                    file.useLines { lines ->
                        lines.mapNotNull { line ->
                            if (line.isBlank()) {
                                null
                            } else {
                                runCatching {
                                    json.decodeFromString(DiagnosticEntry.serializer(), line)
                                }.getOrNull()
                            }
                        }.toList()
                    }
                }.getOrDefault(emptyList())
            }
            .distinctBy { it.id }
            .sortedBy { it.timestamp }
    }

    private fun readCrashLocked(): DiagnosticEntry? {
        if (!crashFile.isFile) return null
        return runCatching {
            json.decodeFromString(
                DiagnosticEntry.serializer(),
                crashFile.readText(Charsets.UTF_8),
            )
        }.getOrNull()
    }

    private companion object {
        const val NAME = "diagnostics"
        const val CURRENT_NAME = "diagnostics.log"
        const val CRASH_NAME = "crash.json"
    }
}
