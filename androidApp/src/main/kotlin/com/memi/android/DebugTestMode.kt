package com.memi.android

import android.content.Context
import android.content.pm.ApplicationInfo
import java.io.File

/**
 * 调试测试会话标记。
 *
 * CLI 在 `test begin` 时创建 `files/.debug_test_mode`，`test end` 恢复数据时移除。
 * 只有 debuggable 构建才会命中；release 即使文件存在也不会改变行为。
 */
internal object DebugTestMode {
    const val MARKER = ".debug_test_mode"

    fun isEnabled(context: Context): Boolean {
        val debuggable =
            context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return debuggable && File(context.filesDir, MARKER).isFile
    }
}
