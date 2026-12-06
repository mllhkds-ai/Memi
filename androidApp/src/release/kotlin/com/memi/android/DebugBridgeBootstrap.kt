package com.memi.android

import android.app.Application
import org.koin.core.Koin

/** release 变体：调试桥不参与编译，保持空实现。 */
internal fun startDebugBridge(application: Application, koin: Koin) = Unit
