package nz.home.healthexport

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import nz.home.healthexport.core.BpReading
import nz.home.healthexport.core.DailyAgg
import nz.home.healthexport.core.ExerciseSession
import nz.home.healthexport.core.HourAgg
import nz.home.healthexport.core.SAMSUNG_HEALTH
import nz.home.healthexport.core.SleepSession
import nz.home.healthexport.core.SleepStage
import nz.home.healthexport.core.Spo2Reading
import nz.home.healthexport.core.StageKind
import nz.home.healthexport.core.WeightReading
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass

/** Reads Health Connect and converts records to the plain models in `core`. */
class HealthReader(context: Context, private val zone: ZoneId) {

    private val client = HealthConnectClient.getOrCreate(context)
    private val samsung = setOf(DataOrigin(SAMSUNG_HEALTH))

    companion object {
        val DATA_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(BloodPressureRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        )
        val ALL_PERMISSIONS: Set<String> = DATA_PERMISSIONS + setOf(
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND,
            HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY,
        )

        fun isAvailable(context: Context): Boolean =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }

    suspend fun grantedPermissions(): Set<String> =
        client.permissionController.getGrantedPermissions()

    fun backgroundReadSupported(): Boolean =
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    /** Daily steps and heart rate for each local day from [from] to [toExclusive], Samsung Health only. */
    suspend fun daily(from: LocalDate, toExclusive: LocalDate): List<DailyAgg> {
        val out = mutableListOf<DailyAgg>()
        var chunk = from
        while (chunk.isBefore(toExclusive)) {
            val end = minOf(chunk.plusDays(31), toExclusive)
            // Health Connect returned no steps for the first day of every request (seen on the
            // S24 Ultra, 2026-12-12), so each request starts a day early and that day is dropped.
            val groups = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(
                    metrics = setOf(
                        StepsRecord.COUNT_TOTAL,
                        HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX,
                        RestingHeartRateRecord.BPM_AVG,
                    ),
                    timeRangeFilter = TimeRangeFilter.between(chunk.minusDays(1).atStartOfDay(), end.atStartOfDay()),
                    timeRangeSlicer = Period.ofDays(1),
                    dataOriginFilter = samsung,
                ),
            )
            groups.filter { !it.startTime.toLocalDate().isBefore(chunk) }.forEach { g ->
                out += DailyAgg(
                    date = g.startTime.toLocalDate(),
                    steps = g.result[StepsRecord.COUNT_TOTAL],
                    hrAvg = g.result[HeartRateRecord.BPM_AVG],
                    hrMin = g.result[HeartRateRecord.BPM_MIN],
                    hrMax = g.result[HeartRateRecord.BPM_MAX],
                    restingAvg = g.result[RestingHeartRateRecord.BPM_AVG],
                )
            }
            chunk = end
        }
        return out
    }

    /** Hourly heart rate buckets on the hour, Samsung Health only. */
    suspend fun hourlyHeartRate(from: LocalDate, until: Instant): List<HourAgg> {
        val out = mutableListOf<HourAgg>()
        var chunk = from.atStartOfDay(zone).toInstant()
        while (chunk.isBefore(until)) {
            val end = minOf(chunk.plus(Duration.ofDays(7)), until)
            client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(
                    metrics = setOf(
                        HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN,
                        HeartRateRecord.BPM_MAX, HeartRateRecord.MEASUREMENTS_COUNT,
                    ),
                    timeRangeFilter = TimeRangeFilter.between(chunk, end),
                    timeRangeSlicer = Duration.ofHours(1),
                    dataOriginFilter = samsung,
                ),
            ).forEach { g ->
                out += HourAgg(
                    start = g.startTime,
                    avg = g.result[HeartRateRecord.BPM_AVG],
                    min = g.result[HeartRateRecord.BPM_MIN],
                    max = g.result[HeartRateRecord.BPM_MAX],
                    samples = g.result[HeartRateRecord.MEASUREMENTS_COUNT],
                )
            }
            chunk = end
        }
        return out
    }

    suspend fun weights(from: Instant, until: Instant): List<WeightReading> =
        readAll(WeightRecord::class, from, until).map {
            WeightReading(it.time, it.weight.inKilograms, it.metadata.dataOrigin.packageName)
        }

    suspend fun bloodPressure(from: Instant, until: Instant): List<BpReading> =
        readAll(BloodPressureRecord::class, from, until).map {
            BpReading(
                time = it.time,
                systolic = it.systolic.inMillimetersOfMercury,
                diastolic = it.diastolic.inMillimetersOfMercury,
                position = when (it.bodyPosition) {
                    BloodPressureRecord.BODY_POSITION_SITTING_DOWN -> "sitting"
                    BloodPressureRecord.BODY_POSITION_STANDING_UP -> "standing"
                    BloodPressureRecord.BODY_POSITION_LYING_DOWN -> "lying"
                    BloodPressureRecord.BODY_POSITION_RECLINING -> "reclining"
                    else -> ""
                },
                arm = when (it.measurementLocation) {
                    BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM -> "left upper arm"
                    BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_UPPER_ARM -> "right upper arm"
                    BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_WRIST -> "left wrist"
                    BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_WRIST -> "right wrist"
                    else -> ""
                },
                source = it.metadata.dataOrigin.packageName,
            )
        }

    suspend fun sleep(from: Instant, until: Instant): List<SleepSession> =
        readAll(SleepSessionRecord::class, from, until, samsung).map { s ->
            SleepSession(
                start = s.startTime,
                end = s.endTime,
                stages = s.stages.map { SleepStage(it.startTime, it.endTime, stageKind(it.stage)) },
                source = s.metadata.dataOrigin.packageName,
            )
        }

    /** All exercise sessions, any app. Distance, calories and heart rate come from the session's own app. */
    suspend fun exercise(from: Instant, until: Instant): List<ExerciseSession> =
        readAll(ExerciseSessionRecord::class, from, until).map { s ->
            val origin = s.metadata.dataOrigin
            val agg = client.aggregate(
                AggregateRequest(
                    metrics = setOf(
                        DistanceRecord.DISTANCE_TOTAL,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                        HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MAX,
                    ),
                    timeRangeFilter = TimeRangeFilter.between(s.startTime, s.endTime),
                    dataOriginFilter = setOf(origin),
                ),
            )
            ExerciseSession(
                start = s.startTime,
                end = s.endTime,
                type = exerciseName(s.exerciseType),
                title = s.title,
                distanceKm = agg[DistanceRecord.DISTANCE_TOTAL]?.inKilometers,
                kcal = agg[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
                hrAvg = agg[HeartRateRecord.BPM_AVG],
                hrMax = agg[HeartRateRecord.BPM_MAX],
                source = origin.packageName,
            )
        }

    suspend fun spo2(from: Instant, until: Instant): List<Spo2Reading> =
        readAll(OxygenSaturationRecord::class, from, until, samsung).map {
            Spo2Reading(it.time, it.percentage.value)
        }

    private suspend fun <T : Record> readAll(
        type: KClass<T>,
        from: Instant,
        until: Instant,
        origins: Set<DataOrigin> = emptySet(),
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(from, until),
                    dataOriginFilter = origins,
                    ascendingOrder = true,
                    pageSize = 1000,
                    pageToken = token,
                ),
            )
            out += resp.records
            token = resp.pageToken
        } while (token != null)
        return out
    }

    private fun stageKind(stage: Int): StageKind = when (stage) {
        SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> StageKind.AWAKE
        SleepSessionRecord.STAGE_TYPE_LIGHT -> StageKind.LIGHT
        SleepSessionRecord.STAGE_TYPE_DEEP -> StageKind.DEEP
        SleepSessionRecord.STAGE_TYPE_REM -> StageKind.REM
        SleepSessionRecord.STAGE_TYPE_SLEEPING -> StageKind.ASLEEP
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> StageKind.OUT_OF_BED
        else -> StageKind.UNKNOWN
    }

    private fun exerciseName(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "running"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "treadmill running"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "stationary cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "pool swimming"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "open water swimming"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "strength training"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "weightlifting"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "elliptical"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "rowing machine"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "stair climbing"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "pilates"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "stretching"
        ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "golf"
        ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT -> "other workout"
        else -> "type $type"
    }
}
