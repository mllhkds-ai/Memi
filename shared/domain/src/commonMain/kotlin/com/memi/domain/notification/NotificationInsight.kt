package com.memi.domain.notification

/**
 * 通知的粗分类。只用于本地统计，不用于「替用户决定」。
 *
 * OTP 单独一类：正文可能含验证码，落库时必须丢掉标题，只留计数。
 */
enum class NotificationCategory {
    OTP,
    PROMO,
    SOCIAL,
    WORK,
    TRAVEL,
    FINANCE,
    SYSTEM,
    OTHER,
}

data class NotificationEntry(
    val packageName: String,
    val appLabel: String,
    val category: NotificationCategory,
    /** 仅非 OTP 保存；OTP 一律为 null。 */
    val title: String?,
    val postedAt: Long,
    val ongoing: Boolean = false,
    val clearable: Boolean = true,
    /** 系统通知 key（包名 + id + tag + user）；同一通知的更新会复用它，用来去重。 */
    val key: String? = null,
)

/**
 * 一条通知里判断「算不算消息通知」需要的信息。
 *
 * 不包含正文以外的内容；正文只用于分类，落库时仍按既有规则隐藏验证码。
 */
data class NotificationSignal(
    val packageName: String,
    val title: String?,
    val text: String?,
    val systemCategory: String?,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val hasMediaSession: Boolean = false,
    val hasProgress: Boolean = false,
    /** MessagingStyle 通知：聊天消息的强信号。 */
    val hasMessageStyle: Boolean = false,
)

data class AppNotificationCount(
    val label: String,
    val count: Int,
)

data class NotificationDigest(
    val total: Int,
    val appCount: Int,
    val categoryCounts: Map<NotificationCategory, Int>,
    val topApps: List<AppNotificationCount>,
    val otpCount: Int,
) {
    val isEmpty: Boolean get() = total == 0
}

/**
 * 规则分类。宁可把不认识的通知归到 OTHER，也不要猜错类别：
 * 通知摘要只需要「哪些应用在吵」，不需要精确理解每一条。
 */
object NotificationClassifier {

    private val OTP = Regex(
        "验证码|校验码|动态码|验证代码|短信验证|verification code|one[- ]time|passcode|\\botp\\b",
        RegexOption.IGNORE_CASE,
    )
    private val FINANCE = Regex(
        "账单|还款|到账|支出|收入|余额|银行|支付|扣款|信用卡|花呗|白条|理财",
        RegexOption.IGNORE_CASE,
    )
    private val TRAVEL = Regex(
        "列车|车次|航班|登机|值机|高铁|火车|快递|取件|驿站|配送|派送|包裹|外卖|订单",
        RegexOption.IGNORE_CASE,
    )
    private val WORK = Regex(
        "会议|日程|审批|打卡|考勤|项目|工单|日报|周报|钉钉|飞书|企业微信|腾讯会议",
        RegexOption.IGNORE_CASE,
    )
    private val PROMO = Regex(
        "促销|优惠|折扣|限时|秒杀|红包|领券|优惠券|大促|满减|特价|降价|上新|直播",
        RegexOption.IGNORE_CASE,
    )

    /** 常见聊天/消息应用。它们未必声明消息类别，但通知通常是消息。 */
    private val MESSAGING_PACKAGES = setOf(
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "com.tencent.tim",
        "com.tencent.wework",
        "com.alibaba.android.rimet",
        "com.ss.android.lark",
        "com.sina.weibo",
        "com.instagram.android",
        "com.whatsapp",
        "org.telegram.messenger",
        "com.facebook.orca",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.android.messaging",
        "com.android.email",
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "jp.naver.line.android",
        "com.samsung.android.messaging",
        "com.microsoft.teams",
        "com.Slack",
        "com.discord",
        "com.xingin.xhs",
        "com.ss.android.ugc.aweme",
        "com.zhiliaoapp.musically",
    )

    /** 系统明确标成消息的类别（Android 的 CATEGORY_MESSAGE 实际值是 "msg"）。 */
    private val MESSAGE_CATEGORIES = setOf("msg", "email", "social")

    /**
     * 明确不是「消息」的类别：闹钟、来电、进度、媒体控制、系统状态等。
     * 这些再频繁也不该被当成有人来找你。
     */
    private val NON_MESSAGE_CATEGORIES = setOf(
        "alarm",
        "call",
        "error",
        "event",
        "location_sharing",
        "missed_call",
        "navigation",
        "progress",
        "promo",
        "recommendation",
        "reminder",
        "service",
        "status",
        "stopwatch",
        "system",
        "transport",
        "voicemail",
        "workout",
    )

    fun classify(
        packageName: String,
        title: String?,
        text: String?,
        systemCategory: String?,
    ): NotificationCategory {
        val content = "${title.orEmpty()} ${text.orEmpty()}"
        return when {
            OTP.containsMatchIn(content) -> NotificationCategory.OTP
            FINANCE.containsMatchIn(content) -> NotificationCategory.FINANCE
            TRAVEL.containsMatchIn(content) -> NotificationCategory.TRAVEL
            WORK.containsMatchIn(content) -> NotificationCategory.WORK
            PROMO.containsMatchIn(content) -> NotificationCategory.PROMO
            packageName in MESSAGING_PACKAGES -> NotificationCategory.SOCIAL
            systemCategory == "msg" ||
                systemCategory == "social" ||
                systemCategory == "email" -> NotificationCategory.SOCIAL
            systemCategory == "promo" -> NotificationCategory.PROMO
            systemCategory == "event" -> NotificationCategory.WORK
            systemCategory == "transport" -> NotificationCategory.TRAVEL
            packageName == "android" ||
                packageName.startsWith("com.android.systemui") ||
                packageName == "com.android.settings" -> NotificationCategory.SYSTEM
            else -> NotificationCategory.OTHER
        }
    }

    /**
     * 只让「消息通知」进入统计。
     *
     * 播放控制、下载/上传进度、前台服务、系统状态、促销推送等都不算；
     * 同一通知的更新由调用方按 key 去重，这里只负责判断类型。
     */
    fun isMessageNotification(signal: NotificationSignal): Boolean {
        if (signal.ongoing || signal.groupSummary) return false
        if (signal.hasMediaSession || signal.hasProgress) return false
        if (isSystemPackage(signal.packageName)) return false

        val category = signal.systemCategory?.lowercase()
        if (category in NON_MESSAGE_CATEGORIES) return false
        if (category in MESSAGE_CATEGORIES) return true
        if (signal.hasMessageStyle) return true
        if (signal.packageName in MESSAGING_PACKAGES) return true

        // 没有类别信息的老应用：按内容判断，明确不是消息的一律不统计。
        return when (classify(signal.packageName, signal.title, signal.text, null)) {
            NotificationCategory.OTP,
            NotificationCategory.SOCIAL,
            NotificationCategory.WORK,
            -> true

            else -> false
        }
    }

    private fun isSystemPackage(packageName: String): Boolean =
        packageName == "android" ||
            packageName.startsWith("com.android.systemui") ||
            packageName.startsWith("com.android.settings") ||
            (packageName.startsWith("com.android.") && packageName !in MESSAGING_PACKAGES)
}

object NotificationDigestBuilder {

    private val DISPLAY_ORDER = listOf(
        NotificationCategory.SOCIAL,
        NotificationCategory.WORK,
        NotificationCategory.PROMO,
        NotificationCategory.TRAVEL,
        NotificationCategory.FINANCE,
        NotificationCategory.SYSTEM,
        NotificationCategory.OTHER,
    )

    fun build(entries: List<NotificationEntry>): NotificationDigest {
        val categoryCounts = entries.groupingBy { it.category }.eachCount()
        val topApps = entries.groupingBy { it.appLabel }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(3)
            .map { AppNotificationCount(it.key, it.value) }
        return NotificationDigest(
            total = entries.size,
            appCount = entries.map { it.packageName }.toSet().size,
            categoryCounts = categoryCounts,
            topApps = topApps,
            otpCount = categoryCounts[NotificationCategory.OTP] ?: 0,
        )
    }

    fun render(digest: NotificationDigest): String {
        if (digest.isEmpty) return "今天到现在还没有消息通知。"
        return buildString {
            append("今天到现在收到 ${digest.total} 条消息通知，来自 ${digest.appCount} 个应用。")
            DISPLAY_ORDER.forEach { category ->
                val count = digest.categoryCounts[category] ?: 0
                if (count > 0) {
                    append("\n· ${label(category)} $count 条")
                }
            }
            if (digest.topApps.isNotEmpty()) {
                append("\n最多的是 ")
                append(digest.topApps.joinToString("、") { "${it.label}（${it.count}）" })
                append("。")
            }
            if (digest.otpCount > 0) {
                append("\n验证码 ${digest.otpCount} 条已隐藏，没有保存内容。")
            }
        }
    }

    fun label(category: NotificationCategory): String = when (category) {
        NotificationCategory.OTP -> "验证码"
        NotificationCategory.PROMO -> "促销"
        NotificationCategory.SOCIAL -> "社交"
        NotificationCategory.WORK -> "工作"
        NotificationCategory.TRAVEL -> "出行/快递"
        NotificationCategory.FINANCE -> "账单/金融"
        NotificationCategory.SYSTEM -> "系统"
        NotificationCategory.OTHER -> "其他"
    }
}

/** 平台侧实现；设置页只依赖这个接口，不碰 Android 的 Notification 对象。 */
interface NotificationDigestSource {
    suspend fun today(): NotificationDigest

    /** 指定时间段的聚合，用于周/月回顾；默认退化为今天。 */
    suspend fun between(startMillis: Long, endMillis: Long): NotificationDigest = today()
}
