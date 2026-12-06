package com.memi.data

import com.memi.domain.backup.LocalDataEvents
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 进程内单例。恢复只在设置/引导页手动触发，频率极低，
 * 不需要持久化，也不需要跨进程。
 */
class DefaultLocalDataEvents : LocalDataEvents {

    // replay = 1：恢复完成时如果某个 ViewModel 还没开始收集（例如引导页恢复完才创建 Chat），
    // 它创建后仍能收到一次"该重新对账了"。
    private val _restoreStarting = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _dataRestored = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)

    override val restoreStarting: SharedFlow<Unit> = _restoreStarting.asSharedFlow()
    override val dataRestored: SharedFlow<Unit> = _dataRestored.asSharedFlow()

    override fun notifyRestoreStarting() {
        _restoreStarting.tryEmit(Unit)
    }

    override fun notifyDataRestored() {
        _dataRestored.tryEmit(Unit)
    }
}
