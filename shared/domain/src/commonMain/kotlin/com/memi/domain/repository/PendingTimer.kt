package com.memi.domain.repository

import kotlinx.serialization.Serializable

/**
 * 一条排上但还没响的倒计时。
 *
 * [notificationId] 既是通知 id，也是 PendingIntent 的 requestCode——
 * 取消提醒时要靠它把原来那一个闹钟找回来。
 */
@Serializable
data class PendingTimer(
    val notificationId: Int,
    val triggerAt: Long,
    val minutes: Int,
    val label: String?,
    val createdAt: Long,
)
