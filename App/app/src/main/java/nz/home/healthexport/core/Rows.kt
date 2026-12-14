package nz.home.healthexport.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

/** The export files: name and header. Every data file has a `date` column used by the rolling-window merge. */
object ExportFiles {
    val STEPS = "steps_daily.csv" to listOf("date", "steps", "source")
    val HR_HOURLY = "heart_rate_hourly.csv" to
        listOf("date", "hour_start", "bpm_avg", "bpm_min", "bpm_max", "samples", "source")
    val HR_DAILY = "heart_rate_daily.csv" to
        listOf("date", "resting_bpm", "bpm_avg", "bpm_min", "bpm_max", "source")
    val WEIGHT = "weight.csv" to listOf("timestamp", "date", "weight_kg", "source")
    val BP = "blood_pressure.csv" to
        listOf("timestamp", "date", "systolic", "diastolic", "body_position", "arm", "source")
    val SLEEP = "sleep.csv" to listOf(
        "date", "bedtime", "wake_time", "asleep_min", "awake_min",
        "light_min", "deep_min", "rem_min", "source",
    )
    val EXERCISE = "exercise.csv" to listOf(
        "date", "start", "end", "duration_min", "type", "title",
        "distance_km", "calories_kcal", "hr_avg", "hr_max", "source",
    )
    val SPO2 = "spo2_daily.csv" to listOf(
        "date", "avg_pct", "min_pct", "readings", "overnight_avg_pct", "overnight_min_pct", "source",
    )
    val SUMMARY = "daily_summary.csv" to listOf(
        "date", "weight_kg", "weight_time", "bp_systolic", "bp_diastolic", "bp_readings", "bp_times",
        "steps", "sleep_asleep_min", "sleep_bedtime", "sleep_wake_time",
    )
    val LOG = "export_log.csv" to
        listOf("run_time", "trigger", "result", "window_start", "rows_written", "message")
}

/** Builds CSV rows from Health Connect data, in local time. */
class RowBuilder(private val zone: ZoneId) {

    fun timestamp(t: Instant): String =
        t.truncatedTo(ChronoUnit.SECONDS).atZone(zone).toOffsetDateTime()
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun date(t: Instant): LocalDate = t.atZone(zone).toLocalDate()

    /** Local clock time as HH:mm. */
    fun clock(t: Instant): String = t.atZone(zone).toLocalTime().format(HHMM)

    fun stepsRows(days: List<DailyAgg>): List<List<String>> =
        days.filter { it.steps != null }
            .map { listOf(it.date.toString(), it.steps.toString(), SAMSUNG_HEALTH) }

    fun hrDailyRows(days: List<DailyAgg>): List<List<String>> =
        days.filter { it.hrAvg != null || it.restingAvg != null }
            .map {
                listOf(
                    it.date.toString(), str(it.restingAvg), str(it.hrAvg),
                    str(it.hrMin), str(it.hrMax), SAMSUNG_HEALTH,
                )
            }

    fun hrHourlyRows(hours: List<HourAgg>): List<List<String>> =
        hours.filter { (it.samples ?: 0) > 0 }
            .map {
                val local = it.start.atZone(zone)
                listOf(
                    local.toLocalDate().toString(),
                    local.toLocalTime().truncatedTo(ChronoUnit.HOURS).toString(),
                    str(it.avg), str(it.min), str(it.max), str(it.samples), SAMSUNG_HEALTH,
                )
            }

    fun weightRows(readings: List<WeightReading>): List<List<String>> =
        readings.sortedBy { it.time }.map {
            listOf(timestamp(it.time), date(it.time).toString(), fmt(it.kg, 2), it.source)
        }

    fun bpRows(readings: List<BpReading>): List<List<String>> =
        dedupBloodPressure(readings).map {
            listOf(
                timestamp(it.time), date(it.time).toString(),
                it.systolic.roundToLong().toString(), it.diastolic.roundToLong().toString(),
                it.position, it.arm, it.source,
            )
        }

    /** One row per sleep session, dated by the local day it ended (the wake-up day). */
    fun sleepRows(sessions: List<SleepSession>): List<List<String>> =
        sessions.sortedBy { it.start }.map { s ->
            fun minutes(vararg kinds: StageKind): Long = stageMinutes(s, *kinds)

            val hasStages = s.stages.isNotEmpty()
            val asleep = asleepMinutes(s)
            val detailed = s.stages.any { it.kind in setOf(StageKind.LIGHT, StageKind.DEEP, StageKind.REM) }
            listOf(
                date(s.end).toString(), timestamp(s.start), timestamp(s.end),
                asleep.toString(),
                if (hasStages) minutes(StageKind.AWAKE).toString() else "",
                if (detailed) minutes(StageKind.LIGHT).toString() else "",
                if (detailed) minutes(StageKind.DEEP).toString() else "",
                if (detailed) minutes(StageKind.REM).toString() else "",
                s.source,
            )
        }

    fun exerciseRows(sessions: List<ExerciseSession>): List<List<String>> =
        sessions.sortedBy { it.start }.map {
            listOf(
                date(it.start).toString(), timestamp(it.start), timestamp(it.end),
                Duration.between(it.start, it.end).toMinutes().toString(),
                it.type, it.title ?: "",
                it.distanceKm?.let { d -> fmt(d, 2) } ?: "",
                it.kcal?.let { k -> fmt(k, 0) } ?: "",
                str(it.hrAvg), str(it.hrMax), it.source,
            )
        }

    /**
     * One row per local day with readings. Overnight figures use readings inside the sleep
     * sessions that ended that day.
     */
    fun spo2Rows(readings: List<Spo2Reading>, sleep: List<SleepSession>): List<List<String>> =
        readings.groupBy { date(it.time) }.toSortedMap().map { (day, rs) ->
            val nights = sleep.filter { date(it.end) == day }
            val overnight = rs.filter { r -> nights.any { !r.time.isBefore(it.start) && !r.time.isAfter(it.end) } }
            listOf(
                day.toString(),
                fmt(rs.map { it.pct }.average(), 1),
                fmt(rs.minOf { it.pct }, 1),
                rs.size.toString(),
                if (overnight.isEmpty()) "" else fmt(overnight.map { it.pct }.average(), 1),
                if (overnight.isEmpty()) "" else fmt(overnight.minOf { it.pct }, 1),
                SAMSUNG_HEALTH,
            )
        }

    /**
     * One row per local day with any of weight, blood pressure, steps or sleep: the figures the
     * Health logs take, so logging is a straight copy.
     * - Weight: the day's first weigh-in.
     * - Blood pressure: the day's first group, i.e. the first reading plus any others within
     *   [BP_GROUP_MINUTES] of it, averaged and rounded half up to a whole mmHg. A single reading
     *   is shown with a count of 1. Later readings stay in blood_pressure.csv only.
     * - Steps: the Samsung Health daily total.
     * - Sleep: the longest sleep session ending that day, so naps are left out.
     */
    fun summaryRows(
        days: List<DailyAgg>,
        weights: List<WeightReading>,
        bp: List<BpReading>,
        sleep: List<SleepSession>,
    ): List<List<String>> {
        val stepsByDay = days.filter { it.steps != null }.associate { it.date to it.steps!! }
        val weightByDay = weights.groupBy { date(it.time) }.mapValues { (_, ws) -> ws.minBy { it.time } }
        val bpByDay = dedupBloodPressure(bp).groupBy { date(it.time) }.mapValues { (_, rs) -> firstBpGroup(rs) }
        val sleepByDay = sleep.groupBy { date(it.end) }
            .mapValues { (_, ss) -> ss.maxBy { Duration.between(it.start, it.end) } }

        val dates = (stepsByDay.keys + weightByDay.keys + bpByDay.keys + sleepByDay.keys).toSortedSet()
        return dates.map { day ->
            val w = weightByDay[day]
            val g = bpByDay[day]
            val s = sleepByDay[day]
            listOf(
                day.toString(),
                w?.let { fmt(it.kg, 2) } ?: "",
                w?.let { clock(it.time) } ?: "",
                g?.let { rs -> rs.map { it.systolic }.average().roundToLong().toString() } ?: "",
                g?.let { rs -> rs.map { it.diastolic }.average().roundToLong().toString() } ?: "",
                g?.size?.toString() ?: "",
                g?.joinToString(";") { clock(it.time) } ?: "",
                stepsByDay[day]?.toString() ?: "",
                s?.let { asleepMinutes(it).toString() } ?: "",
                s?.let { clock(it.start) } ?: "",
                s?.let { clock(it.end) } ?: "",
            )
        }
    }

    private fun str(v: Long?): String = v?.toString() ?: ""

    companion object {
        /** Blood pressure readings within this many minutes of the day's first reading are one group. */
        const val BP_GROUP_MINUTES = 30L

        private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun fmt(v: Double, decimals: Int): String = String.format(Locale.ROOT, "%.${decimals}f", v)
    }
}

/** The first reading of a day's readings plus any others within [RowBuilder.BP_GROUP_MINUTES] of it. */
private fun firstBpGroup(readings: List<BpReading>): List<BpReading> {
    val sorted = readings.sortedBy { it.time }
    val first = sorted.first().time
    return sorted.filter { Duration.between(first, it.time).toMinutes() <= RowBuilder.BP_GROUP_MINUTES }
}

private fun stageMinutes(s: SleepSession, vararg kinds: StageKind): Long =
    s.stages.filter { it.kind in kinds }.sumOf { Duration.between(it.start, it.end).toMinutes() }

/** Minutes asleep: the sleep stages if recorded, else the whole session. */
private fun asleepMinutes(s: SleepSession): Long =
    if (s.stages.isNotEmpty()) {
        stageMinutes(s, StageKind.LIGHT, StageKind.DEEP, StageKind.REM, StageKind.ASLEEP)
    } else {
        Duration.between(s.start, s.end).toMinutes()
    }

/**
 * Blood pressure readings with the same minute and the same values from different apps are one
 * reading: keep the OMRON connect copy. Readings are never averaged here.
 */
fun dedupBloodPressure(readings: List<BpReading>): List<BpReading> =
    readings.groupBy {
        Triple(it.time.truncatedTo(ChronoUnit.MINUTES), it.systolic.roundToLong(), it.diastolic.roundToLong())
    }.values.flatMap { group ->
        if (group.map { it.source }.distinct().size > 1) {
            listOf(group.firstOrNull { it.source == OMRON_CONNECT } ?: group.first())
        } else {
            group
        }
    }.sortedBy { it.time }
