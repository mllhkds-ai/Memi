package com.memi.domain

import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationClassifier
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationEntry
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertTrue(text.contains("4 条通知"))
        assertTrue(text.contains("社交 2 条"))
        assertTrue(text.contains("验证码 1 条已隐藏"))
        assertTrue(!text.contains("123456"))
    }

    @Test
    fun `empty digest is gentle`() {
        val text = NotificationDigestBuilder.render(NotificationDigestBuilder.build(emptyList()))
        assertTrue(text.contains("还没有通知"))
    }
}
