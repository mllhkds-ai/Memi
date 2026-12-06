package com.memi.android.voice

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.memi.domain.speech.AudioRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 端侧录音：16 kHz / 单声道 / 16-bit PCM，采集后封装成 WAV。
 *
 * 采集放在独立线程里持续进行，[stop] 只负责收尾，
 * 所以"按住说话、松手发送"可以立刻拿到音频，不会继续录下去。
 * 仍受 DeepSeek ASR 的限制：最长 120 秒、8 MiB。
 */
class AndroidAudioRecorder(private val context: android.content.Context) : AudioRecorder {

    @Volatile
    private var recorder: AudioRecord? = null

    @Volatile
    private var captureThread: Thread? = null

    @Volatile
    private var buffer = ByteArrayOutputStream()

    @Volatile
    private var cancelled = false

    @Volatile
    override var isRecording: Boolean = false
        private set

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    override val supported: Boolean
        get() = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    override fun start() {
        if (isRecording) return
        if (!supported) throw SecurityException("还没有录音权限")
        cancelled = false
        _amplitude.value = 0f
        buffer = ByteArrayOutputStream()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) throw IllegalStateException("这台设备不支持录音")
        val bufferSize = maxOf(minBuffer, SAMPLE_RATE * 2)
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            throw IllegalStateException("录音设备被占用，稍后再试")
        }

        recorder = audioRecord
        audioRecord.startRecording()
        isRecording = true

        captureThread = thread(name = "MemiRecorder", start = true) {
            val chunk = ByteArray(READ_CHUNK)
            val startedAt = System.currentTimeMillis()
            var smoothedLevel = 0f
            while (isRecording) {
                if (System.currentTimeMillis() - startedAt > MAX_DURATION_MS) break
                val read = audioRecord.read(chunk, 0, chunk.size)
                if (read > 0) {
                    synchronized(buffer) {
                        val room = MAX_PCM_BYTES - buffer.size()
                        if (room > 0) buffer.write(chunk, 0, min(read, room))
                    }
                    val instant = computeNormalizedLevel(chunk, read)
                    smoothedLevel = smoothedLevel * 0.35f + instant * 0.65f
                    _amplitude.value = smoothedLevel
                } else if (read < 0) {
                    break
                }
            }
            _amplitude.value = 0f
            // 到达时长上限时主动收尾，避免继续占用麦克风。
            if (isRecording) isRecording = false
        }
    }

    override suspend fun stop(): ByteArray? = withContext(Dispatchers.IO) {
        val active = recorder ?: return@withContext null
        finish(active)
        val samples = synchronized(buffer) { buffer.toByteArray() }
        buffer = ByteArrayOutputStream()
        if (cancelled || samples.isEmpty()) null else wavWrap(samples)
    }

    override fun cancel() {
        cancelled = true
        _amplitude.value = 0f
        val active = recorder ?: return
        recorder = null
        thread(name = "MemiRecorderCancel", start = true) {
            finish(active)
            buffer = ByteArrayOutputStream()
        }
    }

    private fun finish(active: AudioRecord) {
        isRecording = false
        _amplitude.value = 0f
        runCatching { active.stop() }
        captureThread?.let { runCatching { it.join(1_500) } }
        captureThread = null
        runCatching { active.release() }
        if (recorder === active) recorder = null
    }

    /** 把 16-bit PCM 块转成 0f..1f 的感知响度，供实时声波动效使用。 */
    private fun computeNormalizedLevel(chunk: ByteArray, bytesRead: Int): Float {
        val sampleCount = bytesRead / 2
        if (sampleCount <= 0) return 0f
        var sumSquares = 0.0
        var i = 0
        while (i + 1 < bytesRead) {
            val sample = ((chunk[i + 1].toInt() shl 8) or (chunk[i].toInt() and 0xFF)).toShort().toDouble()
            sumSquares += sample * sample
            i += 2
        }
        val rms = sqrt(sumSquares / sampleCount) / 32768.0
        // 人声正常说话 RMS 常在 0.02~0.25 区间，用开方压缩动态范围，低噪部分略作门限过滤。
        val curved = sqrt(rms).toFloat() * 2.2f
        return if (curved < 0.05f) 0f else curved.coerceIn(0f, 1f)
    }

    private fun wavWrap(pcm: ByteArray): ByteArray {
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val blockAlign = CHANNELS * BITS_PER_SAMPLE / 8
        val dataSize = min(pcm.size, MAX_PCM_BYTES)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(CHANNELS.toShort())
        header.putInt(SAMPLE_RATE)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray())
        header.putInt(dataSize)

        val wav = ByteArray(44 + dataSize)
        System.arraycopy(header.array(), 0, wav, 0, 44)
        System.arraycopy(pcm, 0, wav, 44, dataSize)
        return wav
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        /** 50ms 一块，兼顾采样稳定与 20fps 波形刷新跟手度。 */
        const val READ_CHUNK = 1600
        const val MAX_DURATION_MS = 120_000L
        const val MAX_PCM_BYTES = 8 * 1024 * 1024 - 44
    }
}
