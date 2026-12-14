package com.memi.domain.health

/**
 * 一次运动与健康快照。
 *
 * 数据来自系统「健康连接」（Health Connect）；手表/手环/体脂秤等只要把数据同步到
 * 健康连接，就会汇总到这里。这里只保留聚合值，不保存原始记录，也不进备份。
 */
data class HealthSnapshot(
    /** 读取本身是否成功；false 时调用方应展示「读不到」而不是「今天没运动」。 */
    val available: Boolean = false,
    val stepsToday: Int = 0,
    val stepsWeek: Int = 0,
    val distanceTodayMeters: Double = 0.0,
    val activeCaloriesToday: Double = 0.0,
    val averageHeartRateToday: Int? = null,
    val restingHeartRate: Int? = null,
    val sleepMinutesLastNight: Int? = null,
    val workoutMinutesWeek: Int = 0,
    /** 最近 7 天的运动，按开始时间倒序，最多保留几条。 */
    val workouts: List<HealthWorkout> = emptyList(),
    /** 数据来源应用，例如「华为运动健康」「Wear OS」。 */
    val sources: List<String> = emptyList(),
    /** 手表/手环等设备型号；没有设备信息时为空。 */
    val devices: List<String> = emptyList(),
) {
    val hasData: Boolean
        get() = stepsToday > 0 || stepsWeek > 0 || distanceTodayMeters > 0.0 ||
            activeCaloriesToday > 0.0 || averageHeartRateToday != null ||
            restingHeartRate != null || sleepMinutesLastNight != null ||
            workoutMinutesWeek > 0 || workouts.isNotEmpty()

    val hasWatchData: Boolean get() = devices.isNotEmpty()
}

data class HealthWorkout(
    val label: String,
    val startAt: Long,
    val minutes: Int,
    val source: String? = null,
)

/**
 * 一段时间的运动与健康汇总，用于周/月回顾和「她怎么看」。
 *
 * 与每日快照分开：回顾关心的是这段时间一共/平均动了多少，而不是今天截止到此刻的数字。
 */
data class HealthPeriodSummary(
    val available: Boolean = false,
    val days: Int = 0,
    val stepsTotal: Int = 0,
    val stepsDailyAverage: Int = 0,
    val distanceMeters: Double = 0.0,
    val activeCalories: Double = 0.0,
    val workoutCount: Int = 0,
    val workoutMinutes: Int = 0,
    val workoutTypes: List<String> = emptyList(),
    val sleepAverageMinutes: Int? = null,
    val sleepNights: Int = 0,
    val averageHeartRate: Int? = null,
    val restingHeartRate: Int? = null,
    val sources: List<String> = emptyList(),
    val devices: List<String> = emptyList(),
) {
    val hasData: Boolean
        get() = stepsTotal > 0 || distanceMeters > 0.0 || activeCalories > 0.0 ||
            workoutCount > 0 || sleepAverageMinutes != null ||
            averageHeartRate != null || restingHeartRate != null

    val hasWatchData: Boolean get() = devices.isNotEmpty()
}

enum class HealthAccess {
    GRANTED,
    PERMISSION_REQUIRED,
    PROVIDER_UNAVAILABLE,
}

/** 平台侧实现；生活页只依赖这个接口，不碰 Health Connect 的 Android 类型。 */
interface HealthDataSource {
    suspend fun access(): HealthAccess

    suspend fun snapshot(): HealthSnapshot

    /** 最近 [days] 天（含今天）的运动健康汇总，用于周/月回顾。 */
    suspend fun periodSummary(days: Int): HealthPeriodSummary =
        HealthPeriodSummary(days = days)
}

/**
 * 需要向 Health Connect 申请的读权限。
 *
 * 用字符串放在 commonMain，是为了让设置页和 Android 实现共用同一份清单；
 * 这里没有 Android 依赖。
 */
object HealthPermissions {
    const val READ_STEPS = "android.permission.health.READ_STEPS"
    const val READ_DISTANCE = "android.permission.health.READ_DISTANCE"
    const val READ_ACTIVE_CALORIES_BURNED = "android.permission.health.READ_ACTIVE_CALORIES_BURNED"
    const val READ_EXERCISE = "android.permission.health.READ_EXERCISE"
    const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
    const val READ_RESTING_HEART_RATE = "android.permission.health.READ_RESTING_HEART_RATE"
    const val READ_SLEEP = "android.permission.health.READ_SLEEP"

    val READ_ALL: Set<String> = linkedSetOf(
        READ_STEPS,
        READ_DISTANCE,
        READ_ACTIVE_CALORIES_BURNED,
        READ_EXERCISE,
        READ_HEART_RATE,
        READ_RESTING_HEART_RATE,
        READ_SLEEP,
    )

    /** 拿到步数权限就算能读；其余项目按已授权的部分尽量展示。 */
    const val REQUIRED_FOR_ACCESS = READ_STEPS
}
