package com.memi.ui.theme

import androidx.compose.runtime.compositionLocalOf
import com.memi.domain.model.PersonaDraft

/**
 * 当前助手昵称，由根页面从人格仓库统一提供。
 *
 * 各页面里的“她/米米”这类代称直接读这里，避免改名后某些角落还停在默认名字。
 * 默认值只用于预览或测试时没有 Provider 的场景。
 */
val LocalAssistantName = compositionLocalOf { PersonaDraft.DEFAULT_NAME }
