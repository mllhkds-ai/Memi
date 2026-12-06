package com.memi.domain.capability

import kotlinx.coroutines.flow.StateFlow

/**
 * Memi 需要的系统能力。
 *
 * 这里刻意只描述「能力」而不是「权限」：同一个能力可能由运行时权限、特殊访问、
 * 系统设置开关或 Shizuku 提供。UI 只关心「有没有」，不关心「怎么拿到的」。
 */
enum class CapabilityId {
    NOTIFICATIONS,
    EXACT_ALARM,
    BATTERY_UNRESTRICTED,
    NOTIFICATION_ACCESS,
    USAGE_ACCESS,
    DND_ACCESS,
}

enum class CapabilityState {
    GRANTED,
    MISSING,
    /** 当前系统版本没有这个概念（例如 Android 12 以下的精确闹钟权限）。 */
    UNSUPPORTED,
    ERROR,
}

data class CapabilityStatus(
    val id: CapabilityId,
    val state: CapabilityState,
    val detail: String? = null,
) {
    val granted: Boolean get() = state == CapabilityState.GRANTED
}

/**
 * Shizuku 的可用状态。没有安装/没有运行/没有授权都要分开：
 * 三种情况给用户的下一步完全不同（装、激活、点允许）。
 */
data class ShizukuStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean = false,
    val version: Int = 0,
    val uid: Int = -1,
    val message: String = "未检测",
) {
    val ready: Boolean get() = running && permissionGranted

    val stageLabel: String
        get() = when {
            ready -> "已连接"
            running -> "未授权"
            installed -> "未运行"
            else -> "未安装"
        }
}

data class CapabilityResult(
    val success: Boolean,
    val message: String,
    val status: CapabilityStatus? = null,
)

/**
 * 能力网关：Android 侧实现，commonMain 只依赖这个接口。
 *
 * 约定：
 * - [request] 只做「用户刚刚点了一下」的授权动作，绝不后台静默调用；
 * - Shizuku 不可用时返回失败 + 手动设置提示，由 UI 跳系统设置；
 * - 成功与否以真实系统 API 复验为准，不以 shell 退出码为准。
 */
interface CapabilityGateway {
    val shizuku: StateFlow<ShizukuStatus>

    fun refreshShizuku()

    /** 请求 Shizuku 授权（会弹 Shizuku 自己的确认框）。 */
    fun requestShizukuPermission()

    suspend fun statuses(): List<CapabilityStatus>

    suspend fun status(id: CapabilityId): CapabilityStatus

    suspend fun request(id: CapabilityId): CapabilityResult
}
