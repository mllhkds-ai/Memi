package com.memi.android

import android.app.Application
import com.memi.debugbridge.DebugBridgeInstaller
import org.koin.core.Koin

/**
 * debug 变体：启动 loopback 调试桥。
 *
 * 真实实现放在 debug 源集，release 源集是空函数；这样 `MemiApp` 不需要任何
 * 运行时分支，release 也就不可能链接到调试桥代码。
 */
internal fun startDebugBridge(application: Application, koin: Koin) {
    DebugBridgeInstaller.install(application, koin)
}
