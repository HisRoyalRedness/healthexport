package nz.home.healthexport.core

import java.time.Instant
import java.time.LocalDate

/** Plain data read from Health Connect, free of Android types so the row logic can be unit tested. */

const val SAMSUNG_HEALTH = "com.sec.android.app.shealth"
const val OMRON_CONNECT = "jp.co.omron.healthcare.omron_connect"

/** One local day's aggregates, Samsung Health only. */
data class DailyAgg(
    val date: LocalDate,
    val steps: Long?,
    val hrAvg: Long?,
    val hrMin: Long?,
    val hrMax: Long?,
    val restingAvg: Long?,
)

/** One clock hour of heart rate, Samsung Health only. */
data class HourAgg(
    val start: Instant,
    val avg: Long?,
    val min: Long?,
    val max: Long?,
    val samples: Long?,
)

data class WeightReading(val time: Instant, val kg: Double, val source: String)

data class BpReading(
    val time: Instant,
    val systolic: Double,
    val diastolic: Double,
    val position: String,
    val arm: String,
    val source: String,
)

enum class StageKind { AWAKE, LIGHT, DEEP, REM, ASLEEP, OUT_OF_BED, UNKNOWN }

data class SleepStage(val start: Instant, val end: Instant, val kind: StageKind)

data class SleepSession(
    val start: Instant,
    val end: Instant,
    val stages: List<SleepStage>,
    val source: String,
)

data class ExerciseSession(
    val start: Instant,
    val end: Instant,
    val type: String,
    val title: String?,
    val distanceKm: Double?,
    val kcal: Double?,
    val hrAvg: Long?,
    val hrMax: Long?,
    val source: String,
)

data class Spo2Reading(val time: Instant, val pct: Double)
