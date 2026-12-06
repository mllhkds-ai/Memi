package com.memi.feature.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 从其他应用「分享到 Memi」的文本入口。
 *
 * 只预填到输入框，不自动发送：分享经常要补一句"你看这个"，
 * 直接替用户发出去会把话说死；发不发由用户按发送键决定。
 */
object SharedTextBus {

    private const val MAX_CHARS = 2000

    private val _text = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = _text.asStateFlow()

    fun publish(raw: String?) {
        val trimmed = raw?.trim()?.take(MAX_CHARS)
        _text.value = trimmed?.takeIf { it.isNotEmpty() }
    }

    fun consume() {
        _text.value = null
    }
}
