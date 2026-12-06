package com.memi.android.review

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewScheduler
import java.util.Calendar

/**
 * 周/月回顾的固定时间：周日 22:00、每月 1 日 22:00。
 *
 * 只负责「到点拉起生成器」；生成失败或进程被杀时，下次启动/开机重排。
 */
object ReviewGenerationScheduler {

    private const val WEEKLY_REQUEST = 9301
    private const val MONTHLY_REQUEST = 9302
    private const val HOUR = 22
    const val EXTRA_PERIOD = "review_period"

    fun refresh(context: Context, enabled: Boolean) {
        if (enabled) {
            schedule(context, ReviewPeriod.WEEK, WEEKLY_REQUEST, nextWeekly())
            schedule(context, ReviewPeriod.MONTH, MONTHLY_REQUEST, nextMonthly())
        } else {
            cancel(context, ReviewPeriod.WEEK, WEEKLY_REQUEST)
            cancel(context, ReviewPeriod.MONTH, MONTHLY_REQUEST)
        }
    }

    private fun schedule(context: Context, period: ReviewPeriod, request: Int, triggerAt: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = pendingIntent(context, period, request)
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                alarm.canScheduleExactAlarms()
            if (exact) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        }
    }

    private fun cancel(context: Context, period: ReviewPeriod, request: Int) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarm.cancel(pendingIntent(context, period, request)) }
    }

    private fun pendingIntent(context: Context, period: ReviewPeriod, request: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, ReviewGenerationReceiver::class.java)
                .putExtra(EXTRA_PERIOD, period.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun nextWeekly(): Long {
        val now = Calendar.getInstance()
        val target = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            // Calendar.SUNDAY = 1
            val days = (Calendar.SUNDAY - get(Calendar.DAY_OF_WEEK) + 7) % 7
            add(Calendar.DAY_OF_YEAR, days)
        }
        if (!target.after(now)) target.add(Calendar.DAY_OF_YEAR, 7)
        return target.timeInMillis
    }

    private fun nextMonthly(): Long {
        val now = Calendar.getInstance()
        val target = (now.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (!after(now)) add(Calendar.MONTH, 1)
        }
        return target.timeInMillis
    }
}

class AndroidReviewScheduler(
    context: Context,
    private val featureToggleRepository: FeatureToggleRepository,
) : ReviewScheduler {

    private val appContext = context.applicationContext

    override fun refresh() {
        ReviewGenerationScheduler.refresh(
            context = appContext,
            enabled = featureToggleRepository.toggles.value.weeklyReview,
        )
    }
}
