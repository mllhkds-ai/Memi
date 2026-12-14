package com.memi.domain

import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationClassifier
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationEntry
import com.memi.domain.notification.NotificationSignal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationInsightTest {

    @Test
    fun `otp wins over everything else`() {
        val category = NotificationClassifier.classify(
            packageName = "com.example.bank",
            title = "验证码 123456",
            text = "您的支付验证码是 123456，5 分钟内有效",
            systemCategory = "msg",
        )
        assertEquals(NotificationCategory.OTP, category)
    }

    @Test
    fun `promo and travel are classified`() {
        assertEquals(
            NotificationCategory.PROMO,
            NotificationClassifier.classify("com.taobao", "限时秒杀", "满减优惠券", null),
        )
        assertEquals(
            NotificationCategory.TRAVEL,
            NotificationClassifier.classify("com.example", "快递已到驿站", null, null),
        )
    }

    @Test
    fun `social packages and system category`() {
        assertEquals(
            NotificationCategory.SOCIAL,
            NotificationClassifier.classify("com.tencent.mm", "张三", "在吗", null),
        )
        assertEquals(
            NotificationCategory.SOCIAL,
            NotificationClassifier.classify("com.example.chat", "新消息", null, "msg"),
        )
        assertEquals(
            NotificationCategory.SYSTEM,
            NotificationClassifier.classify("com.android.systemui", "已连接充电器", null, null),
        )
    }

    @Test
    fun `digest hides otp title and renders counts`() {
        val entries = listOf(
            NotificationEntry("com.tencent.mm", "微信", NotificationCategory.SOCIAL, "张三", 1),
            NotificationEntry("com.tencent.mm", "微信", NotificationCategory.SOCIAL, "李四", 2),
            NotificationEntry("com.taobao", "淘宝", NotificationCategory.PROMO, "限时秒杀", 3),
            NotificationEntry("com.example.bank", "银行", NotificationCategory.OTP, null, 4),
        )
        val digest = NotificationDigestBuilder.build(entries)

        assertEquals(4, digest.total)
        assertEquals(3, digest.appCount)
        assertEquals(2, digest.categoryCounts[NotificationCategory.SOCIAL])
        assertEquals(1, digest.otpCount)
        assertEquals("微信", digest.topApps.first().label)

        val text = NotificationDigestBuilder.render(digest)
        assertTrue(text.contains("4 条消息通知"))
        assertTrue(text.contains("社交 2 条"))
        assertTrue(text.contains("验证码 1 条已隐藏"))
        assertTrue(!text.contains("123456"))
    }

    @Test
    fun `empty digest is gentle`() {
        val text = NotificationDigestBuilder.render(NotificationDigestBuilder.build(emptyList()))
        assertTrue(text.contains("还没有消息通知"))
    }

    @Test
    fun `message notifications from chat apps are counted`() {
        assertTrue(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.tencent.mm",
                    title = "张三",
                    text = "在吗",
                    systemCategory = null,
                ),
            ),
        )
        assertTrue(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.example.chat",
                    title = "李四",
                    text = "晚上吃饭",
                    systemCategory = null,
                    hasMessageStyle = true,
                ),
            ),
        )
        assertTrue(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.example.sms",
                    title = "银行",
                    text = "验证码 123456",
                    systemCategory = "msg",
                ),
            ),
        )
    }

    @Test
    fun `playback progress summary and system notifications are ignored`() {
        assertFalse(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.netease.cloudmusic",
                    title = "正在播放",
                    text = "晴天",
                    systemCategory = "transport",
                    ongoing = true,
                    hasMediaSession = true,
                ),
            ),
        )
        assertFalse(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.tencent.mm",
                    title = "微信",
                    text = "3 条消息",
                    systemCategory = null,
                    groupSummary = true,
                ),
            ),
        )
        assertFalse(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.example.download",
                    title = "下载中",
                    text = "50%",
                    systemCategory = "progress",
                    hasProgress = true,
                ),
            ),
        )
        assertFalse(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.android.systemui",
                    title = "已连接充电器",
                    text = null,
                    systemCategory = "status",
                ),
            ),
        )
        assertFalse(
            NotificationClassifier.isMessageNotification(
                NotificationSignal(
                    packageName = "com.taobao",
                    title = "限时秒杀",
                    text = "满减优惠券",
                    systemCategory = null,
                ),
            ),
        )
    }
}
