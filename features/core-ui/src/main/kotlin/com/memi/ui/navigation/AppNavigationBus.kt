package com.memi.ui.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 应用内的一级页面。桌面小组件等外部入口按这个枚举跳转。 */
enum class AppPage(val route: String) {
    CHAT("chat"),
    MEMORY("memory"),
    LIFE("life"),
    PERSONA("persona"),
    SETTINGS("settings"),
}

data class AppNavigationRequest(
    val page: AppPage,
    val openChatCards: Boolean = false,
    val id: Long = System.nanoTime(),
)

/**
 * 外部入口（桌面小组件、通知等）到 Compose 导航的一跳。
 *
 * 进程可能刚被唤起，所以请求先放在 StateFlow 里，由根页面消费；
 * 引导页还没完成时请求会保留，完成后再跳，不会丢。
 */
object AppNavigationBus {

    private val _request = MutableStateFlow<AppNavigationRequest?>(null)
    val request: StateFlow<AppNavigationRequest?> = _request.asStateFlow()

    fun navigate(page: AppPage, openChatCards: Boolean = false) {
        _request.value = AppNavigationRequest(
            page = page,
            openChatCards = openChatCards,
        )
    }

    fun consume(id: Long) {
        if (_request.value?.id == id) {
            _request.value = null
        }
    }
}
