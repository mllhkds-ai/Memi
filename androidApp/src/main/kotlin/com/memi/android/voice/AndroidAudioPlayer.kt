package com.memi.android.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.util.Log
import com.memi.domain.speech.AudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 播放 TTS 返回的 16-bit / 24 kHz 单声道 WAV。
 * 用 AudioTrack 直接写 PCM，去掉 44 字节 WAV 头。
 */
class AndroidAudioPlayer : AudioPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var track: AudioTrack? = null

    @Volatile
    override var isPlaying: Boolean = false
        private set

    override fun play(
        wav: ByteArray,
        playbackRate: Float,
        playbackPitch: Float,
        onComplete: (() -> Unit)?,
    ) {
        stop()
        val pcm = stripWavHeader(wav) ?: run {
            Log.w(TAG, "invalid wav payload: ${wav.size} bytes")
            onComplete?.invoke()
            return
        }
        if (pcm.isEmpty()) {
            onComplete?.invoke()
            return
        }
        val bufferSize = maxOf(AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT), pcm.size)
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AUDIO_FORMAT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_CONFIG)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .build()
        // 音色固定后，用本地播放参数表达人格差异；不支持时退回正常播报。
        if (playbackRate != 1f || playbackPitch != 1f) {
            runCatching {
                audioTrack.playbackParams = PlaybackParams()
                    .setSpeed(playbackRate.coerceIn(0.5f, 2f))
                    .setPitch(playbackPitch.coerceIn(0.5f, 2f))
            }.onFailure { Log.w(TAG, "playback params not supported", it) }
        }
        track = audioTrack
        isPlaying = true
        audioTrack.setNotificationMarkerPosition(pcm.size / 2)
        audioTrack.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(audioTrack: AudioTrack?) {
                isPlaying = false
                onComplete?.invoke()
            }

            override fun onPeriodicNotification(audioTrack: AudioTrack?) = Unit
        })
        audioTrack.play()
        scope.launch {
            runCatching { audioTrack.write(pcm, 0, pcm.size) }
                .onFailure { Log.e(TAG, "playback write failed", it) }
        }
    }

    override fun stop() {
        isPlaying = false
        track?.let { current ->
            runCatching {
                if (current.state == AudioTrack.STATE_INITIALIZED) current.stop()
            }
            current.release()
        }
        track = null
    }

    override fun release() = stop()

    private fun stripWavHeader(wav: ByteArray): ByteArray? {
        if (wav.size < 44) return null
        val riff = String(wav, 0, 4, Charsets.US_ASCII)
        val wave = String(wav, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return wav

        val buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        while (offset + 8 <= wav.size) {
            val chunkId = String(wav, offset, 4, Charsets.US_ASCII)
            // WAV 的块长度是 32 位无符号数；流式 WAV 常用 0xFFFFFFFF 表示长度未知。
            val chunkSize = buffer.getInt(offset + 4).toLong() and 0xFFFF_FFFFL
            val chunkStart = offset + 8L
            if (chunkId == "data") {
                val available = (wav.size - chunkStart).coerceAtLeast(0L)
                val length = if (chunkSize == 0xFFFF_FFFFL || chunkSize > available) {
                    Log.d(TAG, "streaming wav data chunk, using $available remaining bytes")
                    available
                } else {
                    chunkSize
                }
                if (length <= 0L) return ByteArray(0)
                return wav.copyOfRange(chunkStart.toInt(), (chunkStart + length).toInt())
            }
            val next = chunkStart + chunkSize + (chunkSize % 2L)
            if (next <= offset.toLong() || next > wav.size.toLong()) return null
            offset = next.toInt()
        }
        return null
    }

    private companion object {
        const val TAG = "MemiPlayer"
        const val SAMPLE_RATE = 24_000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }
}
