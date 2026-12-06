package com.memi.android.insight

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.insight.AppUsage
import com.memi.domain.insight.UsageSnapshot
import com.memi.domain.insight.UsageStatsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * 按需读取系统用量，不常驻采集、不建后台任务。
 *
 * 用户打开「生活观察」时才查一次最近 7 天；数据在内存里聚合成分钟数，
 * 原始事件不落库。读不到（没授权/系统不提供）时返回 available=false，
 * 而不是返回一个「今天 0 分钟」的假快照。
 */
class AndroidUsageStatsSource(
    context: Context,
    private val featureToggleRepository: FeatureToggleRepository? = null,
) : UsageStatsSource {

    private val appContext = context.applicationContext
    private val labels = ConcurrentHashMap<String, String>()

    override suspend fun snapshot(days: Int): UsageSnapshot = withContext(Dispatchers.IO) {
        if (featureToggleRepository?.toggles?.value?.observation != true) {
            return@withContext UsageSnapshot(available = false, days = days)
        }
        if (!hasUsageAccess()) {
            return@withContext UsageSnapshot(available = false, days = days)
        }
        val manager = appContext.getSystemService(UsageStatsManager::class.java)
            ?: return@withContext UsageSnapshot(available = false, days = days)

        val now = System.currentTimeMillis()
        val todayStart = startOfDay(now)
        val weekStart = todayStart - (days - 1) * DAY_MS
        val todayStats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, todayStart, now)
            ?: emptyList()
        val weekStats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, weekStart, now)
            ?: emptyList()

        val todayByPackage = todayStats
            .filter { it.totalTimeInForeground > 0 }
            .groupBy { it.packageName }
            .mapValues { (_, stats) -> stats.sumOf { it.totalTimeInForeground } }
        val todayTotal = todayByPackage.values.sum()
        val weekTotal = weekStats.sumOf { it.totalTimeInForeground }
        val topApps = todayByPackage.entries
            .sortedByDescending { it.value }
            .take(TOP_APPS)
            .map { (packageName, millis) ->
                AppUsage(
                    packageName = packageName,
                    appLabel = label(packageName),
                    minutes = (millis / 60_000L).toInt(),
                )
            }

        val late = lateNight(manager, weekStart, now)
        UsageSnapshot(
            available = true,
            days = days,
            todayMinutes = (todayTotal / 60_000L).toInt(),
            weekMinutes = (weekTotal / 60_000L).toInt(),
            topApps = topApps,
            lateNightDays = late.days,
            lastLateNightAt = late.lastAt,
            longestTodayMinutes = topApps.firstOrNull()?.minutes ?: 0,
            longestTodayApp = topApps.firstOrNull()?.appLabel,
        )
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * 「过了 1 点还在用」：只看应用回到前台的时刻，1:00–5:59 记为一次。
     * 不判断用户是在工作还是娱乐，所以只输出「最后活跃在 1 点后」这个事实。
     */
    @Suppress("DEPRECATION")
    private fun lateNight(
        manager: UsageStatsManager,
        from: Long,
        to: Long,
    ): LateNight {
        val events = manager.queryEvents(from, to) ?: return LateNight()
        val lastByDay = HashMap<Int, Long>()
        val event = UsageEvents.Event()
        var scanned = 0
        while (events.hasNextEvent() && scanned < MAX_EVENTS) {
            events.getNextEvent(event)
            scanned++
            if (event.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND) continue
            val calendar = Calendar.getInstance().apply { timeInMillis = event.timeStamp }
            val hour = calendar.get(Calendar.HOUR_OF_DAY)
            if (hour !in LATE_NIGHT_START_HOUR until LATE_NIGHT_END_HOUR) continue
            val key = calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
            val previous = lastByDay[key]
            if (previous == null || event.timeStamp > previous) {
                lastByDay[key] = event.timeStamp
            }
        }
        return LateNight(
            days = lastByDay.size,
            lastAt = lastByDay.values.maxOrNull(),
        )
    }

    private fun label(packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            val info = appContext.packageManager.getApplicationInfo(packageName, 0)
            appContext.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
    }

    private fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private data class LateNight(val days: Int = 0, val lastAt: Long? = null)

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val TOP_APPS = 5
        const val MAX_EVENTS = 50_000
        const val LATE_NIGHT_START_HOUR = 1
        const val LATE_NIGHT_END_HOUR = 6
    }
}
