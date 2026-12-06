package com.memi.domain.diagnostics

import kotlinx.serialization.Serializable

/** 诊断页/诊断包里的运行环境。全部是设备与构建信息，不含用户数据。 */
@Serializable
data class DebugEnvironment(
    val appVersion: String = "",
    val versionCode: Long = 0L,
    val buildType: String = "",
    val packageName: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 0,
    val manufacturer: String = "",
    val model: String = "",
    val abi: String = "",
    val locale: String = "",
    val timeZone: String = "",
    val screen: String = "",
    val storageFreeBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
)
