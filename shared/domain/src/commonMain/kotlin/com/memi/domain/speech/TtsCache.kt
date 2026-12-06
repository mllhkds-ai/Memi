package com.memi.domain.speech

/**
 * 播报音频的持久化缓存。
 *
 * TTS 是"文字进、音频出"的确定性接口：同一段文字 + 同一个音色，合成出来的音频是一样的。
 * 所以键就是这两者本身，与消息 id、会话、时间都无关——同一条回复重播能命中，
 * 不同消息里出现同一句话也能命中。
 *
 * 语速和音高不参与合成（它们是本地播放时调 AudioTrack 的参数），因此不进键：
 * 否则用户把语速从 0.9 调到 1.1，整条历史就得重新请求一遍。
 *
 * 实现约定：读不到、读坏了、超限被淘汰，一律当作未命中返回 null，由调用方回退到网络。
 * 缓存永远不是正确性的一部分，只是省掉一次往返。
 */
interface TtsCache {
    suspend fun get(text: String, voiceId: String): ByteArray?

    /** 写入；实现内部负责容量淘汰。失败可以静默——播报不依赖它。 */
    suspend fun put(text: String, voiceId: String, wav: ByteArray)
}
