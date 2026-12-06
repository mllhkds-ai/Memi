package com.memi.domain.notification

/**
 * 每日摘要的调度口子。
 *
 * 由 Android 侧实现（AlarmManager），common 只负责在开关变化、开机、启动时
 * 通知它「按当前开关重新排一次」；具体 22:00 的时区/精确闹钟策略不泄漏到上层。
 */
interface DigestScheduler {
    fun refresh()
}
