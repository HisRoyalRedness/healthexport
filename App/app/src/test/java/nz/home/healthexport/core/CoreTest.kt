package nz.home.healthexport.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CoreTest {
    private val nz = ZoneId.of("Pacific/Auckland")
    private val rb = RowBuilder(nz)

    /** Local NZ time (daylight time in December, +13:00) as an Instant. */
    private fun t(s: String): Instant = java.time.LocalDateTime.parse(s).atZone(nz).toInstant()

    @Test
    fun csvRoundTripsQuotesCommasAndNewlines() {
        val table = CsvTable(listOf("a", "b"), listOf(listOf("x,y", "say \"hi\""), listOf("line1\nline2", "")))
        assertEquals(table, CsvTable.parse(table.format()))
    }

    @Test
    fun csvParseEmptyIsNull() {
        assertNull(CsvTable.parse(""))
    }

    @Test
    fun mergeKeepsOldRowsAndReplacesWindow() {
        val header = listOf("date", "steps", "source")
        val existing = CsvTable(
            header,
            listOf(
                listOf("2026-12-01", "4000", "s"),
                listOf("2026-12-06", "100", "s"), // inside the window: replaced
            ),
        )
        val fresh = listOf(listOf("2026-12-06", "5200", "s"), listOf("2026-12-07", "6100", "s"))
        val merged = mergeWindow(existing, header, fresh, LocalDate.of(2026, 12, 6))
        assertEquals(
            listOf(listOf("2026-12-01", "4000", "s"), listOf("2026-12-06", "5200", "s"), listOf("2026-12-07", "6100", "s")),
            merged.rows,
        )
    }

    @Test
    fun mergeRemapsColumnsByName() {
        val old = CsvTable(listOf("date", "steps"), listOf(listOf("2026-11-11", "3809")))
        val header = listOf("date", "steps", "source")
        val merged = mergeWindow(old, header, emptyList(), LocalDate.of(2026, 12, 1))
        assertEquals(listOf(listOf("2026-11-11", "3809", "")), merged.rows)
    }

    @Test
    fun mergeDropsFreshRowsBeforeWindow() {
        val header = listOf("date", "steps", "source")
        val merged = mergeWindow(null, header, listOf(listOf("2026-11-30", "1", "s")), LocalDate.of(2026, 12, 1))
        assertEquals(emptyList<List<String>>(), merged.rows)
    }

    @Test
    fun bpDuplicateFromTwoAppsKeepsOmron() {
        val a = BpReading(t("2026-12-12T07:05:12"), 132.0, 84.0, "sitting", "", SAMSUNG_HEALTH)
        val b = BpReading(t("2026-12-12T07:05:40"), 132.0, 84.0, "sitting", "left upper arm", OMRON_CONNECT)
        val second = BpReading(t("2026-12-12T07:06:30"), 128.0, 82.0, "sitting", "left upper arm", OMRON_CONNECT)
        val out = dedupBloodPressure(listOf(a, b, second))
        assertEquals(listOf(b, second), out)
    }

    @Test
    fun bpSameAppSameMinuteKeepsBoth() {
        val a = BpReading(t("2026-12-12T07:05:00"), 130.0, 80.0, "", "", OMRON_CONNECT)
        val b = BpReading(t("2026-12-12T07:05:50"), 130.0, 80.0, "", "", OMRON_CONNECT)
        assertEquals(2, dedupBloodPressure(listOf(a, b)).size)
    }

    @Test
    fun timestampUsesLocalOffset() {
        assertEquals("2026-12-12T07:05:00+13:00", rb.timestamp(t("2026-12-12T07:05:00")))
    }

    @Test
    fun hourlyRowsAreOnTheHourAndSkipEmptyHours() {
        val rows = rb.hrHourlyRows(
            listOf(
                HourAgg(t("2026-12-12T00:00:00"), 62, 58, 70, 12),
                HourAgg(t("2026-12-12T01:00:00"), null, null, null, 0),
            ),
        )
        assertEquals(listOf(listOf("2026-12-12", "00:00", "62", "58", "70", "12", SAMSUNG_HEALTH)), rows)
    }

    @Test
    fun sleepIsDatedByWakeDayAndSumsStages() {
        val s = SleepSession(
            t("2026-12-11T22:30:00"), t("2026-12-12T06:30:00"),
            listOf(
                SleepStage(t("2026-12-11T22:30:00"), t("2026-12-11T22:45:00"), StageKind.AWAKE),
                SleepStage(t("2026-12-11T22:45:00"), t("2026-12-12T02:45:00"), StageKind.LIGHT),
                SleepStage(t("2026-12-12T02:45:00"), t("2026-12-12T04:15:00"), StageKind.DEEP),
                SleepStage(t("2026-12-12T04:15:00"), t("2026-12-12T06:30:00"), StageKind.REM),
            ),
            SAMSUNG_HEALTH,
        )
        val row = rb.sleepRows(listOf(s)).single()
        assertEquals("2026-12-12", row[0])
        assertEquals("465", row[3]) // 240 + 90 + 135 asleep
        assertEquals(listOf("15", "240", "90", "135"), row.subList(4, 8))
    }

    @Test
    fun sleepWithoutStagesUsesDurationAndBlankStages() {
        val s = SleepSession(t("2026-12-11T23:00:00"), t("2026-12-12T06:00:00"), emptyList(), SAMSUNG_HEALTH)
        val row = rb.sleepRows(listOf(s)).single()
        assertEquals("420", row[3])
        assertEquals(listOf("", "", "", ""), row.subList(4, 8))
    }

    @Test
    fun spo2OvernightUsesThatNightsSleep() {
        val night = SleepSession(t("2026-12-11T23:00:00"), t("2026-12-12T06:00:00"), emptyList(), SAMSUNG_HEALTH)
        val readings = listOf(
            Spo2Reading(t("2026-12-12T02:00:00"), 93.0),
            Spo2Reading(t("2026-12-12T04:00:00"), 95.0),
            Spo2Reading(t("2026-12-12T12:00:00"), 98.0),
        )
        val row = rb.spo2Rows(readings, listOf(night)).single()
        assertEquals(listOf("2026-12-12", "95.3", "93.0", "3", "94.0", "93.0", SAMSUNG_HEALTH), row)
    }

    @Test
    fun stepsSkipDaysWithNoData() {
        val rows = rb.stepsRows(
            listOf(
                DailyAgg(LocalDate.of(2026, 11, 11), 3809, null, null, null, null),
                DailyAgg(LocalDate.of(2026, 11, 12), null, null, null, null, null),
            ),
        )
        assertEquals(listOf(listOf("2026-11-11", "3809", SAMSUNG_HEALTH)), rows)
    }
}
