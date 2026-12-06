package com.memi.domain.memory

/**
 * 记忆整理的时机由平台层决定：用户不该看见「正在整理记忆」这件事。
 *
 * 聊天页只负责在聊完一轮之后 [nudge] 一下，真正的整理交给后台：
 * 停手一会儿、退到后台、充电空闲，任何用户不会盯着屏幕的时刻。
 * 这样"她记住了"是事后忽然发现的，而不是当场弹一条提示。
 */
interface MemoryMaintenanceScheduler {
    /** 这个会话又多了点内容，找个合适的时机整理。 */
    fun nudge(sessionId: String)

    /** 立刻整理一次（应用退到后台、离开对话页时用），不阻塞调用方。 */
    fun flush()

    companion object {
        val Noop: MemoryMaintenanceScheduler = object : MemoryMaintenanceScheduler {
            override fun nudge(sessionId: String) = Unit
            override fun flush() = Unit
        }
    }
}
