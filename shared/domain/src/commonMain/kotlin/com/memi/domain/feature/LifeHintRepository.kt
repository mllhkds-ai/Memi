package com.memi.domain.feature

import kotlinx.coroutines.flow.StateFlow

/**
 * 生活页顶部「还有几件事没准备好」提示的关闭状态。
 *
 * 记录被关掉的那组提示（签名）；同一组提示不再反复出现，
 * 之后又有新的功能没打开时会重新提醒。
 */
interface LifeHintRepository {
    val dismissedSignature: StateFlow<String?>

    suspend fun dismiss(signature: String)

    /** 提示里的功能都处理完时清掉记录，之后再有新的未开启项时还能重新提醒。 */
    suspend fun clear()
}
