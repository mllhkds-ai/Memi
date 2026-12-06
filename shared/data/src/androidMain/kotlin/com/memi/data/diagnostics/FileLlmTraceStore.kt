package com.memi.data.diagnostics

import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.diagnostics.LlmTurnTrace
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * 大模型调用的本地现场。
 *
 * 只在私有目录保存最近几十轮，用于回答"她为什么这么回"：
 * prompt 长什么样、模型原样吐了什么、首字延迟多久、有没有报错。
 * 默认不进入诊断包——里面是完整对话原文。
 */
class FileLlmTraceStore(
    private val root: File,
    private val maxTraces: Int = 60,
    private val maxFileBytes: Long = 8L * 1024 * 1024,
) : LlmTraceStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val file: File
        get() = File(root, FILE_NAME)

    private val _traces = MutableStateFlow<List<LlmTurnTrace>>(emptyList())
    override val traces: StateFlow<List<LlmTurnTrace>> = _traces.asStateFlow()

    init {
        try {
            root.mkdirs()
        } catch (_: Exception) {
            // 目录建不出来时 record 会忽略写盘，内存里仍可看。
        }
    }

    override fun record(trace: LlmTurnTrace) {
        val bounded = trace.bounded()
        synchronized(lock) {
            val next = (listOf(bounded) + _traces.value.filterNot { it.id == bounded.id })
                .take(maxTraces)
            _traces.value = next
            try {
                root.mkdirs()
                val line = json.encodeToString(LlmTurnTrace.serializer(), bounded) + "\n"
                if (file.length() + line.toByteArray(Charsets.UTF_8).size > maxFileBytes) {
                    rewrite(next)
                } else {
                    file.appendText(line, Charsets.UTF_8)
                }
            } catch (_: Exception) {
                // 调试现场写失败不能影响对话。
            }
        }
    }

    private fun rewrite(traces: List<LlmTurnTrace>) {
        val temp = File(root, "$FILE_NAME.tmp")
        temp.bufferedWriter(Charsets.UTF_8).use { writer ->
            traces.asReversed().forEach { trace ->
                writer.write(json.encodeToString(LlmTurnTrace.serializer(), trace))
                writer.newLine()
            }
        }
        if (!temp.renameTo(file)) {
            file.delete()
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    override suspend fun loadPersisted() {
        synchronized(lock) {
            if (!file.isFile) return@synchronized
            val loaded = runCatching {
                file.useLines { lines ->
                    lines.mapNotNull { line ->
                        if (line.isBlank()) {
                            null
                        } else {
                            runCatching {
                                json.decodeFromString(LlmTurnTrace.serializer(), line)
                            }.getOrNull()
                        }
                    }.toList()
                }
            }.getOrDefault(emptyList())
                .sortedByDescending { it.createdAt }
                .take(maxTraces)
            _traces.value = loaded
        }
    }

    override suspend fun clear() {
        synchronized(lock) {
            try {
                file.delete()
            } catch (_: Exception) {
                // 文件删不掉时下次启动再覆盖。
            }
            _traces.value = emptyList()
        }
    }

    override suspend fun exportJsonl(): String = synchronized(lock) {
        _traces.value.asReversed().joinToString("") { trace ->
            json.encodeToString(LlmTurnTrace.serializer(), trace) + "\n"
        }
    }

    /** 单条 trace 的大小上限：避免一次异常输出把文件撑爆。 */
    private fun LlmTurnTrace.bounded(): LlmTurnTrace = copy(
        system = system.take(MAX_SYSTEM_CHARS),
        messages = messages.take(MAX_MESSAGES).map { message ->
            message.copy(content = message.content.take(MAX_MESSAGE_CHARS))
        },
        rawOutput = rawOutput.take(MAX_OUTPUT_CHARS),
        errorMessage = errorMessage?.take(MAX_ERROR_CHARS),
    )

    private companion object {
        const val FILE_NAME = "llm_traces.jsonl"
        const val MAX_SYSTEM_CHARS = 24_000
        const val MAX_MESSAGES = 48
        const val MAX_MESSAGE_CHARS = 8_000
        const val MAX_OUTPUT_CHARS = 80_000
        const val MAX_ERROR_CHARS = 1_000
    }
}
