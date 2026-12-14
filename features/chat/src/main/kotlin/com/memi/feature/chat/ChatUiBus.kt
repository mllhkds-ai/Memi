package com.memi.feature.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 从外部入口（例如桌面小组件的提醒区域）请求打开对话页的「事件」箱子。
 *
 * 用一次性标志而不是直接打开 Activity：App 可能已经在别的页面，
 * 等对话页真正组合出来后再消费，避免请求丢失。
 */
object ChatUiBus {

    private val _openCards = MutableStateFlow(false)
    val openCards: StateFlow<Boolean> = _openCards.asStateFlow()

    fun requestOpenCards() {
        _openCards.value = true
    }

    fun consumeOpenCards() {
        _openCards.value = false
    }
}
