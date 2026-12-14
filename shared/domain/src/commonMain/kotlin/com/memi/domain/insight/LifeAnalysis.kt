package com.memi.domain.insight

import com.memi.domain.health.HealthSnapshot
import com.memi.domain.notification.NotificationDigest

/**
 * 把已经聚合好的生活数据交给模型，写一两句「她怎么看」。
 *
 * 输入只允许聚合值/观察，不允许通知正文；是否可用由实现判断（模型没接就不显示入口）。
 */
interface LifeAnalysisSource {
    val available: Boolean

    suspend fun analyze(
        usage: UsageSnapshot?,
        digest: NotificationDigest?,
        observations: List<LifeObservation>,
        health: HealthSnapshot? = null,
    ): String?
}
