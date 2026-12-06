package com.memi.domain.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val ZeroAmplitude: StateFlow<Float> = MutableStateFlow(0f)

/**
 * 语音转文字。基于 DeepSeek 独立 ASR 接口：一次上传完整音频，返回完整文本。
 * 输入为 16-bit PCM WAV，最长 120 秒 / 8 MiB。
 */
interface SpeechToText {
    val isConfigured: Boolean

    suspend fun transcribe(wav: ByteArray, fileName: String = "voice.wav"): Result<String>
}

/**
 * 固定的 TTS 音色。
 *
 * DeepSeek 当前只提供 stella / tide 两个音色，且没有语速、情绪参数；
 * 播报差异由本地播放参数（见 [com.memi.domain.model.speechDelivery]）实现。
 */
object TtsVoice {
    const val STELLA = "stella"
    const val TIDE = "tide"
    const val DEFAULT = STELLA
}

/**
 * 文字转语音。基于 DeepSeek 独立 TTS 接口，返回 wav 字节流。
 */
interface TextToSpeech {
    val isConfigured: Boolean

    suspend fun synthesize(text: String, voiceId: String = TtsVoice.DEFAULT): Result<ByteArray>
}

/** 平台录音：开始/停止，返回 16-bit PCM WAV 字节。 */
interface AudioRecorder {
    val isRecording: Boolean
    val supported: Boolean

    /** 实时音量振幅（0f..1f），用于录音波形动画；不提供时固定为 0f。 */
    val amplitude: StateFlow<Float>
        get() = ZeroAmplitude

    fun start()

    /** 停止录音并返回 WAV 字节；未录到有效音频时返回 null。 */
    suspend fun stop(): ByteArray?

    fun cancel()
}

/** 平台播放：播放 WAV 字节，可打断，并允许按人格调整播报语速/音高。 */
interface AudioPlayer {
    val isPlaying: Boolean

    fun play(
        wav: ByteArray,
        playbackRate: Float = 1f,
        playbackPitch: Float = 1f,
        onComplete: (() -> Unit)? = null,
    )

    fun stop()

    fun release()
}
