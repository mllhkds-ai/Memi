package com.memi.domain.backup

import kotlinx.coroutines.flow.SharedFlow

/**
 * 本地数据整体替换前后的通知总线。
 *
 * 恢复不是普通的一次写入：它会删掉当前会话、人格和记忆，再换成备份里的那一份。
 * 常驻的 Chat / Shell ViewModel 手里还攥着旧的 sessionId 和统计值，光靠仓库的
 * Flow 只能刷新列表，刷不掉这些派生状态。所以恢复前先让正在生成的回复停下，
 * 恢复后再让它们重新对账。
 *
 * 单例由 Koin 持有；用 `replay = 1` 避免订阅稍晚一步就漏掉事件。
 */
interface LocalDataEvents {
    /** 即将开始覆盖本地数据：正在生成/朗读的一方应立刻停下。 */
    val restoreStarting: SharedFlow<Unit>

    /** 覆盖已经完成：各 ViewModel 重新读取会话、天数等派生状态。 */
    val dataRestored: SharedFlow<Unit>

    fun notifyRestoreStarting()

    fun notifyDataRestored()
}
