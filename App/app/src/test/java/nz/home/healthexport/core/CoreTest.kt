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

    private fun bp(s: String, sys: Double, dia: Double) = BpReading(t(s), sys, dia, "", "", OMRON_CONNECT)

    @Test
    fun summaryAveragesFirstBpPairRoundingHalfUp() {
        // 2026-12-14: 139/76 and 130/77 eight minutes apart -> 134.5/76.5 -> 135/77.
        val row = rb.summaryRows(
            listOf(DailyAgg(LocalDate.of(2026, 12, 14), 4626, null, null, null, null)),
            listOf(WeightReading(t("2026-12-14T07:03:43"), 110.5, SAMSUNG_HEALTH)),
            listOf(bp("2026-12-14T07:08:27", 139.0, 76.0), bp("2026-12-14T07:16:22", 130.0, 77.0)),
            emptyList(),
        ).single()
        assertEquals(
            listOf("2026-12-14", "110.50", "07:03", "135", "77", "2", "07:08;07:16", "4626", "", "", ""),
            row,
        )
    }

    @Test
    fun summaryShowsSingleBpWithCountOne() {
        val row = rb.summaryRows(emptyList(), emptyList(), listOf(bp("2026-12-13T06:50:19", 118.0, 70.0)), emptyList())
            .single()
        assertEquals(listOf("118", "70", "1", "06:50"), row.subList(3, 7))
    }

    @Test
    fun summaryUsesOnlyFirstBpGroupAndFirstWeight() {
        val row = rb.summaryRows(
            emptyList(),
            listOf(
                WeightReading(t("2026-12-15T18:00:00"), 111.2, SAMSUNG_HEALTH),
                WeightReading(t("2026-12-15T07:00:00"), 110.4, SAMSUNG_HEALTH),
            ),
            listOf(
                bp("2026-12-15T07:00:00", 130.0, 80.0),
                bp("2026-12-15T07:30:00", 134.0, 82.0), // 30 min after the first: same group
                bp("2026-12-15T07:31:00", 150.0, 90.0), // 31 min: not in the group
                bp("2026-12-15T19:00:00", 140.0, 88.0), // evening: ignored
            ),
            emptyList(),
        ).single()
        assertEquals(listOf("2026-12-15", "110.40", "07:00", "132", "81", "2", "07:00;07:30"), row.subList(0, 7))
    }

    @Test
    fun summaryUsesLongestSleepEndingThatDay() {
        val night = SleepSession(t("2026-12-14T22:40:00"), t("2026-12-15T06:10:00"), emptyList(), SAMSUNG_HEALTH)
        val nap = SleepSession(t("2026-12-15T14:00:00"), t("2026-12-15T14:40:00"), emptyList(), SAMSUNG_HEALTH)
        val row = rb.summaryRows(emptyList(), emptyList(), emptyList(), listOf(nap, night)).single()
        assertEquals(listOf("2026-12-15", "", "", "", "", "", "", "", "450", "22:40", "06:10"), row)
    }

    @Test
    fun summaryHasOneSortedRowPerDayWithAnyData() {
        val rows = rb.summaryRows(
            listOf(
                DailyAgg(LocalDate.of(2026, 12, 13), 14332, null, null, null, null),
                DailyAgg(LocalDate.of(2026, 12, 12), null, null, null, null, null),
            ),
            listOf(WeightReading(t("2026-12-14T07:03:00"), 110.5, SAMSUNG_HEALTH)),
            emptyList(),
            emptyList(),
        )
        assertEquals(listOf("2026-12-13", "2026-12-14"), rows.map { it[0] })
    }
}
