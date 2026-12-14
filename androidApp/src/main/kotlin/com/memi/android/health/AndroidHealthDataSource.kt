package com.memi.android.health

import android.content.Context
import android.content.pm.PackageManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.health.HealthAccess
import com.memi.domain.health.HealthDataSource
import com.memi.domain.health.HealthPeriodSummary
import com.memi.domain.health.HealthPermissions
import com.memi.domain.health.HealthSnapshot
import com.memi.domain.health.HealthWorkout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/**
 * 从系统「健康连接」读取步数、运动、心率、睡眠等聚合数据。
 *
 * 只读、只取汇总：不写 Health Connect，不保存原始记录；
 * 手表/手环只要把数据同步到健康连接，就能在这里看到，并保留数据来源应用/设备。
 */
class AndroidHealthDataSource(
    context: Context,
    private val featureToggleRepository: FeatureToggleRepository? = null,
) : HealthDataSource {

    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val appLabels = ConcurrentHashMap<String, String>()

    override suspend fun access(): HealthAccess = withContext(Dispatchers.IO) {
        if (!isProviderAvailable()) return@withContext HealthAccess.PROVIDER_UNAVAILABLE
        val granted = runCatching {
            client().permissionController.getGrantedPermissions()
        }.getOrNull() ?: return@withContext HealthAccess.PROVIDER_UNAVAILABLE
        if (HealthPermissions.REQUIRED_FOR_ACCESS in granted) {
            HealthAccess.GRANTED
        } else {
            HealthAccess.PERMISSION_REQUIRED
        }
    }

    override suspend fun snapshot(): HealthSnapshot = withContext(Dispatchers.IO) {
        if (!isEnabled()) return@withContext HealthSnapshot(available = false)
        if (!isProviderAvailable()) return@withContext HealthSnapshot(available = false)
        val client = runCatching { client() }.getOrNull()
            ?: return@withContext HealthSnapshot(available = false)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }
            .getOrDefault(emptySet())
        if (HealthPermissions.REQUIRED_FOR_ACCESS !in granted) {
            return@withContext HealthSnapshot(available = false)
        }

        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val todayStart = today.atStartOfDay(zone).toInstant()
        val weekStart = today.minusDays(6).atStartOfDay(zone).toInstant()
        val todayRange = TimeRangeFilter.between(todayStart, now)
        val weekRange = TimeRangeFilter.between(weekStart, now)
        // 昨晚的睡眠可能跨过零点：从今天零点往前 12 小时开始看。
        val sleepRange = TimeRangeFilter.between(todayStart.minus(Duration.ofHours(12)), now)

        val stepsToday = quantify(client, granted, HealthPermissions.READ_STEPS, todayRange, setOf(StepsRecord.COUNT_TOTAL))
            ?.let { it[StepsRecord.COUNT_TOTAL] } ?: 0L
        val stepsWeek = quantify(client, granted, HealthPermissions.READ_STEPS, weekRange, setOf(StepsRecord.COUNT_TOTAL))
            ?.let { it[StepsRecord.COUNT_TOTAL] } ?: 0L
        val distance = quantify(
            client,
            granted,
            HealthPermissions.READ_DISTANCE,
            todayRange,
            setOf(DistanceRecord.DISTANCE_TOTAL),
        )?.let { it[DistanceRecord.DISTANCE_TOTAL] }?.inMeters ?: 0.0
        val activeCalories = quantify(
            client,
            granted,
            HealthPermissions.READ_ACTIVE_CALORIES_BURNED,
            todayRange,
            setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL),
        )?.let { it[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL] }?.inKilocalories ?: 0.0
        val averageHeartRate = quantify(
            client,
            granted,
            HealthPermissions.READ_HEART_RATE,
            todayRange,
            setOf(HeartRateRecord.BPM_AVG),
        )?.let { it[HeartRateRecord.BPM_AVG] }?.toInt()
        val restingHeartRate = quantify(
            client,
            granted,
            HealthPermissions.READ_RESTING_HEART_RATE,
            weekRange,
            setOf(RestingHeartRateRecord.BPM_AVG),
        )?.let { it[RestingHeartRateRecord.BPM_AVG] }?.toInt()

        val sleepSessions = if (HealthPermissions.READ_SLEEP in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = SleepSessionRecord::class,
                        timeRangeFilter = sleepRange,
                        ascendingOrder = false,
                        pageSize = 20,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        // 只算昨晚/今早的睡眠，排除今天下午的午睡被算进「昨晚」。
        val sleepCutoff = todayStart.plus(Duration.ofHours(12))
        val sleepMinutes = sleepSessions
            .filter { it.endTime <= sleepCutoff }
            .filter { Duration.between(it.startTime, it.endTime).toMinutes() >= MIN_SLEEP_SESSION_MINUTES }
            .sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            .takeIf { it > 0 }

        val workouts = if (HealthPermissions.READ_EXERCISE in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = ExerciseSessionRecord::class,
                        timeRangeFilter = weekRange,
                        ascendingOrder = false,
                        pageSize = 100,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val validWorkouts = workouts.filter { it.endTime.isAfter(it.startTime) }
        val workoutMinutesWeek = validWorkouts.sumOf {
            Duration.between(it.startTime, it.endTime).toMinutes()
        }.toInt()

        // 只为收集来源应用/设备；过去 7 天内的步数记录足够代表当前同步来源。
        val stepRecords = if (HealthPermissions.READ_STEPS in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = StepsRecord::class,
                        timeRangeFilter = weekRange,
                        ascendingOrder = false,
                        pageSize = 100,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val sources = linkedSetOf<String>()
        val devices = linkedSetOf<String>()
        collectOrigins(stepRecords, sources, devices)
        collectOrigins(sleepSessions, sources, devices)
        collectOrigins(validWorkouts, sources, devices)

        HealthSnapshot(
            available = true,
            stepsToday = stepsToday.toInt().coerceAtLeast(0),
            stepsWeek = stepsWeek.toInt().coerceAtLeast(0),
            distanceTodayMeters = distance.coerceAtLeast(0.0),
            activeCaloriesToday = activeCalories.coerceAtLeast(0.0),
            averageHeartRateToday = averageHeartRate?.takeIf { it > 0 },
            restingHeartRate = restingHeartRate?.takeIf { it > 0 },
            sleepMinutesLastNight = sleepMinutes?.toInt(),
            workoutMinutesWeek = workoutMinutesWeek,
            workouts = validWorkouts
                .sortedByDescending { it.startTime }
                .take(MAX_WORKOUTS)
                .map { session ->
                    HealthWorkout(
                        label = exerciseLabel(session.exerciseType),
                        startAt = session.startTime.toEpochMilli(),
                        minutes = Duration.between(session.startTime, session.endTime)
                            .toMinutes()
                            .toInt()
                            .coerceAtLeast(1),
                        source = sourceLabel(session.metadata),
                    )
                },
            sources = sources.toList(),
            devices = devices.toList(),
        )
    }

    override suspend fun periodSummary(days: Int): HealthPeriodSummary = withContext(Dispatchers.IO) {
        val safeDays = days.coerceAtLeast(1)
        if (!isEnabled()) return@withContext HealthPeriodSummary(days = safeDays)
        if (!isProviderAvailable()) return@withContext HealthPeriodSummary(days = safeDays)
        val client = runCatching { client() }.getOrNull()
            ?: return@withContext HealthPeriodSummary(days = safeDays)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }
            .getOrDefault(emptySet())
        if (HealthPermissions.REQUIRED_FOR_ACCESS !in granted) {
            return@withContext HealthPeriodSummary(days = safeDays)
        }

        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val start = today.minusDays((safeDays - 1).toLong()).atStartOfDay(zone).toInstant()
        val range = TimeRangeFilter.between(start, now)

        val stepsTotal = quantify(
            client,
            granted,
            HealthPermissions.READ_STEPS,
            range,
            setOf(StepsRecord.COUNT_TOTAL),
        )?.let { it[StepsRecord.COUNT_TOTAL] } ?: 0L
        val distance = quantify(
            client,
            granted,
            HealthPermissions.READ_DISTANCE,
            range,
            setOf(DistanceRecord.DISTANCE_TOTAL),
        )?.let { it[DistanceRecord.DISTANCE_TOTAL] }?.inMeters ?: 0.0
        val activeCalories = quantify(
            client,
            granted,
            HealthPermissions.READ_ACTIVE_CALORIES_BURNED,
            range,
            setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL),
        )?.let { it[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL] }?.inKilocalories ?: 0.0
        val averageHeartRate = quantify(
            client,
            granted,
            HealthPermissions.READ_HEART_RATE,
            range,
            setOf(HeartRateRecord.BPM_AVG),
        )?.let { it[HeartRateRecord.BPM_AVG] }?.toInt()
        val restingHeartRate = quantify(
            client,
            granted,
            HealthPermissions.READ_RESTING_HEART_RATE,
            range,
            setOf(RestingHeartRateRecord.BPM_AVG),
        )?.let { it[RestingHeartRateRecord.BPM_AVG] }?.toInt()

        val sleepSessions = if (HealthPermissions.READ_SLEEP in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = SleepSessionRecord::class,
                        timeRangeFilter = range,
                        ascendingOrder = false,
                        pageSize = 100,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        // 按醒来那天归到一晚；同晚的多段合并后再算平均，避免把午睡当一整晚。
        val sleepByNight = sleepSessions
            .filter { it.endTime.isAfter(it.startTime) }
            .filter { Duration.between(it.startTime, it.endTime).toMinutes() >= MIN_SLEEP_SESSION_MINUTES }
            .groupBy { it.endTime.atZone(zone).toLocalDate() }
            .mapValues { (_, sessions) ->
                sessions.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            }
        val sleepNights = sleepByNight.size
        val sleepAverageMinutes = if (sleepNights > 0) {
            (sleepByNight.values.sum() / sleepNights).toInt()
        } else {
            null
        }

        val workouts = if (HealthPermissions.READ_EXERCISE in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = ExerciseSessionRecord::class,
                        timeRangeFilter = range,
                        ascendingOrder = false,
                        pageSize = 200,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val validWorkouts = workouts.filter { it.endTime.isAfter(it.startTime) }
        val workoutMinutes = validWorkouts.sumOf {
            Duration.between(it.startTime, it.endTime).toMinutes()
        }.toInt()
        val workoutTypes = validWorkouts
            .map { exerciseLabel(it.exerciseType) }
            .distinct()
            .take(MAX_WORKOUT_TYPES)

        val stepRecords = if (HealthPermissions.READ_STEPS in granted) {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = StepsRecord::class,
                        timeRangeFilter = range,
                        ascendingOrder = false,
                        pageSize = 200,
                    ),
                ).records
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val sources = linkedSetOf<String>()
        val devices = linkedSetOf<String>()
        collectOrigins(stepRecords, sources, devices)
        collectOrigins(sleepSessions, sources, devices)
        collectOrigins(validWorkouts, sources, devices)

        HealthPeriodSummary(
            available = true,
            days = safeDays,
            stepsTotal = stepsTotal.toInt().coerceAtLeast(0),
            stepsDailyAverage = (stepsTotal / safeDays).toInt().coerceAtLeast(0),
            distanceMeters = distance.coerceAtLeast(0.0),
            activeCalories = activeCalories.coerceAtLeast(0.0),
            workoutCount = validWorkouts.size,
            workoutMinutes = workoutMinutes,
            workoutTypes = workoutTypes,
            sleepAverageMinutes = sleepAverageMinutes,
            sleepNights = sleepNights,
            averageHeartRate = averageHeartRate?.takeIf { it > 0 },
            restingHeartRate = restingHeartRate?.takeIf { it > 0 },
            sources = sources.toList(),
            devices = devices.toList(),
        )
    }

    private suspend fun quantify(
        client: HealthConnectClient,
        granted: Set<String>,
        permission: String,
        range: TimeRangeFilter,
        metrics: Set<androidx.health.connect.client.aggregate.AggregateMetric<*>>,
    ) = if (permission in granted) {
        runCatching {
            client.aggregate(AggregateRequest(metrics = metrics, timeRangeFilter = range))
        }.getOrNull()
    } else {
        null
    }

    private fun collectOrigins(
        records: List<Record>,
        sources: MutableSet<String>,
        devices: MutableSet<String>,
    ) {
        records.forEach { record ->
            sourceLabel(record.metadata)?.let { sources += it }
            deviceLabel(record.metadata.device)?.let { devices += it }
        }
    }

    private fun sourceLabel(metadata: Metadata): String? {
        val packageName = metadata.dataOrigin.packageName
        if (packageName == appContext.packageName) return null
        val label = appLabels[packageName] ?: runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName).also { appLabels[packageName] = it }
        return label.takeIf { it.isNotBlank() }
    }

    private fun deviceLabel(device: Device?): String? {
        if (device == null) return null
        if (device.type == Device.TYPE_UNKNOWN || device.type == Device.TYPE_PHONE || device.type == Device.TYPE_SCALE) {
            return null
        }
        val label = listOf(device.manufacturer, device.model)
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .joinToString(" ")
        return label.takeIf { it.isNotBlank() }
    }

    private fun client(): HealthConnectClient =
        HealthConnectClient.getOrCreate(appContext)

    private fun isEnabled(): Boolean =
        featureToggleRepository?.toggles?.value?.healthData == true

    private fun isProviderAvailable(): Boolean =
        runCatching { HealthConnectClient.getSdkStatus(appContext) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE) == HealthConnectClient.SDK_AVAILABLE

    private fun exerciseLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "跑步"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "跑步机"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "步行"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "徒步"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "骑行"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "动感单车"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "泳池游泳"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "公开水域游泳"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "瑜伽"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "普拉提"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "力量训练"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "举重"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "高强度间歇"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "椭圆机"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "划船机"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "爬楼"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "爬楼机"
        ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL -> "篮球"
        ExerciseSessionRecord.EXERCISE_TYPE_FOOTBALL_AMERICAN -> "橄榄球"
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "足球"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "羽毛球"
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "网球"
        ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS -> "乒乓球"
        ExerciseSessionRecord.EXERCISE_TYPE_BOXING -> "拳击"
        ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "跳舞"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING -> "划船"
        ExerciseSessionRecord.EXERCISE_TYPE_SKIING -> "滑雪"
        ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING -> "单板滑雪"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "拉伸"
        ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "高尔夫"
        ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING -> "攀岩"
        ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS -> "武术"
        ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS -> "团课"
        ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT -> "运动"
        else -> "运动"
    }

    private companion object {
        const val MIN_SLEEP_SESSION_MINUTES = 30L
        const val MAX_WORKOUTS = 5
        const val MAX_WORKOUT_TYPES = 4
    }
}
