package com.memi.agent.reminder

/**
 * 把「等下一点提醒我喝牛奶」拆成可裁决的槽位。
 *
 * 这里只做**文本 → 槽位**，不做日期算术、不判断排不排：
 * - 「一点」就是 hour=1、period=null，不会偷偷补成凌晨或下午；
 * - 「明天」只记 date=TOMORROW，跨天/过期交给 [ReminderResolver]；
 * - 没有提醒意图的句子直接返回 null，宁可交给模型/闲聊，也不误排。
 */
object ReminderSlotParser {

    private val colonClock = Regex(
        "(今天|明天|后天|今晚)?\\s*(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|半夜)?\\s*" +
            "(\\d{1,2})\\s*[:：]\\s*(\\d{1,2})",
    )
    private val spotClock = Regex(
        "(今天|明天|后天|今晚)?\\s*(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|半夜)?\\s*" +
            "(\\d{1,2}|[零一二两三四五六七八九十]{1,3})\\s*(?:点|时)\\s*" +
            "(半|一刻|(\\d{1,2})\\s*分)?",
    )
    private val chineseDuration = Regex(
        "(\\d{1,3}|[零一二两三四五六七八九十百]{1,4}|半)\\s*(?:个)?\\s*(小时|钟头|分钟|分)",
    )
    private val englishDuration = Regex("(\\d{1,3})\\s*(hour|hr|minute|min)s?")

    /** 只用来从「提醒我明天8点吃药」这种标签里剥掉前导时间。 */
    private val leadingTime = Regex(
        "^(今天|明天|后天|今晚)?\\s*(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|半夜)?\\s*" +
            "(\\d{1,2}|[零一二两三四五六七八九十]{1,3})\\s*" +
            "(?:点|时|[:：]\\d{1,2})\\s*(半|一刻|\\d{1,2}\\s*分)?\\s*",
    )

    /** 「明天下午」「下午」这种只补一个维度的回答；也容忍「今天下」这种输入法截断。 */
    private val DATE_TOKENS = listOf("今天", "明天", "后天", "今晚")
    private val PERIOD_WORDS = listOf(
        "凌晨", "早上", "早晨", "上午", "中午", "下午", "傍晚", "晚上", "夜里", "半夜",
    )

    fun hasReminderIntent(raw: String): Boolean {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return false
        return REMINDER_WORDS.any { it in text } || TIMER_WORDS.any { it in text }
    }

    fun hasCancelIntent(raw: String): Boolean {
        val text = raw.trim()
        // 不把裸「取消」算进来：用户可能在说「取消明天的会议」。
        val words = listOf(
            "取消提醒", "取消这个提醒", "取消刚才那个提醒", "取消刚才的提醒",
            "不用提醒", "不提醒", "别提醒", "不要提醒",
            "算了", "不用了", "不设了", "先不提醒", "先不设",
        )
        return words.any { it in text }
    }

    fun isCorrection(raw: String): Boolean {
        val text = raw.trim()
        val words = listOf("改成", "改到", "换成", "换到", "不是", "不对", "推迟", "提前", "往后", "延后")
        return words.any { it in text }
    }

    /**
     * 一条新的提醒请求：必须自己带提醒意图。
     * 没带时间也返回 draft（只有 label），交给裁决层问「几点」。
     */
    fun parseRequest(raw: String): ReminderDraft? {
        val text = raw.trim()
        if (text.isEmpty() || hasCancelIntent(text)) return null
        val lower = text.lowercase()
        val reminderWord = REMINDER_WORDS.any { it in lower }
        val timerWord = TIMER_WORDS.any { it in lower }
        if (!reminderWord && !timerWord) return null
        // 「昨天早上7点提醒我」是在说过去，不该反过来问"几点"。
        if (PAST_WORDS.any { it in text }) return null

        parseTime(text, ReminderOrigin.RULE)?.let { return it }

        // 「计时器怎么用」「倒计时还有多久」不是请求：没有时长就不当提醒。
        if (!reminderWord) return null
        // 有提醒词但没时间，也要看它是不是真的在提请求；「闹钟怎么关」不该反问你几点。
        if (NON_REQUEST_MARKERS.any { it in text }) return null
        if (REQUEST_MARKERS.none { it in text }) return null

        return ReminderDraft(
            label = cleanedLabel(text),
            // 没解析出时间也可能带着「下周三」这种还没支持的日期，不能当没说过。
            needsExplicitDate = UNSUPPORTED_DATE_WORDS.any { it in lower },
            origin = ReminderOrigin.RULE,
        )
    }

    /**
     * 只要时间槽位，不要求提醒词。
     *
     * 澄清回答（「今天下午一点」）没有「提醒」两个字，但它仍然是时间信息。
     *
     * @param allowTruncatedPeriod 只给澄清回答用：允许「今天下」这种输入法/ASR 截断。
     *   普通新请求保持严格，避免把「今天下雨」当成今天下午。
     */
    fun parseTime(
        raw: String,
        origin: ReminderOrigin = ReminderOrigin.RULE,
        allowTruncatedPeriod: Boolean = false,
    ): ReminderDraft? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        parseClock(text, origin)?.let { return it }
        parseDuration(text, origin)?.let { return it }
        parsePartial(text, origin, allowTruncatedPeriod)?.let { return it }
        return null
    }

    fun parseAnswer(raw: String): ReminderDraft? =
        parseTime(raw, ReminderOrigin.MERGED, allowTruncatedPeriod = true)

    /** 用新回答补 pending 草稿；新回答里明确给出的维度覆盖旧值，没给的沿用旧值。 */
    fun merge(base: ReminderDraft, update: ReminderDraft): ReminderDraft {
        val clockChanged = update.durationMinutes != null || update.hour != null
        return ReminderDraft(
            label = update.label ?: base.label,
            timeText = update.timeText ?: base.timeText,
            date = update.date ?: base.date,
            period = update.period ?: base.period,
            hour = update.hour ?: base.hour,
            minute = if (update.hour != null) update.minute else base.minute,
            durationMinutes = if (clockChanged) update.durationMinutes else base.durationMinutes,
            // 新回答补了日期，就不再欠日期；否则保留原来的"日期没算准"。
            needsExplicitDate = update.needsExplicitDate || (base.needsExplicitDate && update.date == null),
            origin = ReminderOrigin.MERGED,
        )
    }

    private fun parseClock(text: String, origin: ReminderOrigin): ReminderDraft? {
        // 「昨天早上7点」说的是过去，不能排成明天的闹钟。
        if (PAST_WORDS.any { it in text }) return null
        val colon = colonClock.find(text)
        val spot = if (colon == null) spotClock.find(text) else null
        val match = colon ?: spot ?: return null

        val hour: Int
        val minute: Int
        if (colon != null) {
            hour = colon.groupValues[3].toIntOrNull() ?: return null
            minute = colon.groupValues[4].toIntOrNull()?.coerceIn(0, 59) ?: return null
        } else {
            val token = spot!!.groupValues[3]
            hour = token.toIntOrNull() ?: parseChineseNumber(token) ?: return null
            val suffix = spot.groupValues[4]
            minute = when {
                suffix == "半" -> 30
                suffix == "一刻" -> 15
                suffix.isEmpty() -> 0
                else -> spot.groupValues[5].toIntOrNull()?.coerceIn(0, 59) ?: 0
            }
        }
        if (hour !in 0..23 || minute !in 0..59) return null

        val dateToken = match.groupValues[1]
        val periodToken = match.groupValues[2]
        val date = when (dateToken) {
            "今天" -> ReminderDate.TODAY
            "明天" -> ReminderDate.TOMORROW
            "后天" -> ReminderDate.DAY_AFTER
            "今晚" -> ReminderDate.TODAY
            else -> null
        }
        val period = when {
            // 「今晚八点」：日期词里自带时段。
            dateToken == "今晚" -> ReminderPeriod.EVENING
            periodToken == "凌晨" || periodToken == "夜里" || periodToken == "半夜" ->
                ReminderPeriod.EARLY_MORNING
            periodToken == "早上" || periodToken == "早晨" || periodToken == "上午" ->
                ReminderPeriod.MORNING
            periodToken == "中午" -> ReminderPeriod.NOON
            periodToken == "下午" || periodToken == "傍晚" -> ReminderPeriod.AFTERNOON
            periodToken == "晚上" -> ReminderPeriod.EVENING
            else -> null
        }
        return ReminderDraft(
            label = cleanedLabel(text),
            timeText = match.value.trim(),
            date = date,
            period = period,
            hour = hour,
            minute = minute,
            // 「下周三」「月底」还没支持：不能把它当成今天/明天去排。
            needsExplicitDate = dateToken.isBlank() && UNSUPPORTED_DATE_WORDS.any { it in text },
            origin = origin,
        )
    }

    private fun parseDuration(text: String, origin: ReminderOrigin): ReminderDraft? {
        val minutes = parseMinutes(text) ?: return null
        if (minutes <= 0) return null
        return ReminderDraft(
            label = cleanedLabel(text),
            timeText = null,
            durationMinutes = minutes,
            origin = origin,
        )
    }

    private fun parsePartial(
        raw: String,
        origin: ReminderOrigin,
        allowTruncatedPeriod: Boolean,
    ): ReminderDraft? {
        val compact = raw.trim().lowercase().filterNot { it in PARTIAL_FILLER }
        if (compact.isEmpty()) return null

        val dateToken = DATE_TOKENS.firstOrNull { compact.startsWith(it) }
        val rest = if (dateToken != null) compact.removePrefix(dateToken) else compact
        val periodWord = if (rest.isEmpty()) {
            null
        } else {
            PERIOD_WORDS.firstOrNull { it.startsWith(rest) }
        }

        // 没写日期时只认完整时段词：「下」可能是「下周/下面」，不敢当成下午。
        if (dateToken == null && periodWord != null && rest.length < periodWord.length) return null
        // 普通新请求也要求完整时段词；只有澄清回答才容忍「今天下」这种截断。
        if (!allowTruncatedPeriod && periodWord != null && rest.length < periodWord.length) return null
        if (rest.isNotEmpty() && periodWord == null) return null
        if (dateToken == null && periodWord == null) return null

        val date = when (dateToken) {
            "今天" -> ReminderDate.TODAY
            "明天" -> ReminderDate.TOMORROW
            "后天" -> ReminderDate.DAY_AFTER
            "今晚" -> ReminderDate.TODAY
            else -> null
        }
        val period = when {
            dateToken == "今晚" && periodWord == null -> ReminderPeriod.EVENING
            periodWord == null -> null
            periodWord == "凌晨" || periodWord == "夜里" || periodWord == "半夜" ->
                ReminderPeriod.EARLY_MORNING
            periodWord == "早上" || periodWord == "早晨" || periodWord == "上午" ->
                ReminderPeriod.MORNING
            periodWord == "中午" -> ReminderPeriod.NOON
            periodWord == "下午" || periodWord == "傍晚" -> ReminderPeriod.AFTERNOON
            periodWord == "晚上" -> ReminderPeriod.EVENING
            else -> null
        }
        return ReminderDraft(date = date, period = period, origin = origin)
    }

    private fun parseMinutes(text: String): Int? {
        if ("一个半小时" in text || "一小时半" in text) return 90
        var total = 0
        var matched = false

        chineseDuration.findAll(text).forEach { match ->
            val valueText = match.groupValues[1]
            val unit = match.groupValues[2]
            val value = when (valueText) {
                "半" -> 0.5f
                else -> valueText.toIntOrNull()?.toFloat() ?: parseChineseNumber(valueText)?.toFloat()
            } ?: return@forEach
            total += when (unit) {
                "小时", "钟头" -> (value * 60).toInt()
                else -> value.toInt()
            }
            matched = true
        }

        englishDuration.findAll(text).forEach { match ->
            val value = match.groupValues[1].toIntOrNull() ?: return@forEach
            total += if (match.groupValues[2].startsWith("h")) value * 60 else value
            matched = true
        }

        return if (matched && total > 0) total else null
    }

    private fun parseChineseNumber(value: String): Int? {
        if (value.isEmpty()) return null
        var total = 0
        var current = 0
        for (ch in value) {
            when (ch) {
                '零' -> Unit
                '十' -> {
                    if (current == 0) current = 1
                    total += current * 10
                    current = 0
                }
                '百' -> {
                    if (current == 0) current = 1
                    total += current * 100
                    current = 0
                }
                else -> {
                    val digit = when (ch) {
                        '两' -> 2
                        else -> "一二三四五六七八九".indexOf(ch).takeIf { it >= 0 }?.plus(1)
                    } ?: return null
                    current = digit
                }
            }
        }
        return total + current
    }

    private fun extractLabel(raw: String): String? {
        val markers = listOf("提醒我", "叫醒我", "叫我", "提醒一下", " to ")
        for (marker in markers) {
            val index = raw.indexOf(marker)
            if (index < 0) continue
            val tail = raw.substring(index + marker.length)
                .trim()
                .trim('，', ',', ' ', '。', '！', '!', '.', '、')
            if (tail.isNotEmpty() && tail != "一下") {
                return tail.take(MAX_LABEL_CHARS)
            }
        }
        return null
    }

    /** 标签里不该再重复一遍时间：「提醒我明天8点吃药」只留「吃药」。 */
    private fun cleanedLabel(raw: String): String? {
        val label = extractLabel(raw) ?: return null
        val stripped = label
            .replaceFirst(LEADING_LABEL_FILLER, "")
            .replaceFirst(leadingTime, "")
            .trim('，', ',', ' ', '。', '、')
        return stripped.ifBlank { null }?.take(MAX_LABEL_CHARS)
    }

    private const val MAX_LABEL_CHARS = 20
    private val LEADING_LABEL_FILLER =
        Regex("^(一下|一声)?[，,、\\s]*(我要|我想|帮我|给我|麻烦)?[，,、\\s]*")
    private val REMINDER_WORDS = listOf("提醒", "叫我", "叫醒", "闹钟")
    private val TIMER_WORDS = listOf("计时", "倒计时", "定时器", "timer", "remind me")

    /** 没有时间时，只有这些说法才值得反问「几点」；否则「闹钟怎么关」也会被当成请求。 */
    private val REQUEST_MARKERS = listOf(
        "提醒我", "提醒一下", "叫我", "叫醒",
        "设个提醒", "定个提醒", "设个闹钟", "定个闹钟", "帮我记着",
    )

    /** 带这些词的多半是在问功能，不是让你排闹钟。 */
    private val NON_REQUEST_MARKERS = listOf("怎么", "为什么", "干嘛", "做什么", "干什么", "如何")

    private val PAST_WORDS = listOf("昨天", "前天", "上周", "上个月", "去年")

    /** 这些日期说法还没实现；命中时只问，不按今天/明天硬排。 */
    private val UNSUPPORTED_DATE_WORDS = listOf(
        "下周", "下下周", "下个星期", "下个月", "下下个月",
        "本周", "这周", "周末", "周", "星期", "礼拜", "月底", "月初",
    )
    private val PARTIAL_FILLER = setOf(
        ' ', '　', '，', ',', '。', '！', '!', '？', '?', '、',
        '吧', '呢', '啊', '呀', '那', '就', '是', '的', '了', '改', '成', '到', '换', '为',
    )
}
