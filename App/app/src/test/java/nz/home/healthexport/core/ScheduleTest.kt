package nz.home.healthexport.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ScheduleTest {
    private val nz = ZoneId.of("Pacific/Auckland")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(nz)

    @Test
    fun laterTodayWhenTimeNotYetPassed() {
        assertEquals(at("2026-12-12T21:30"), nextOccurrence(at("2026-12-12T17:45"), LocalTime.of(21, 30)))
    }

    @Test
    fun tomorrowWhenTimeHasPassed() {
        assertEquals(at("2026-12-13T09:00"), nextOccurrence(at("2026-12-12T17:45"), LocalTime.of(9, 0)))
    }

    @Test
    fun tomorrowWhenExactlyNow() {
        assertEquals(at("2026-12-13T09:00"), nextOccurrence(at("2026-12-12T09:00"), LocalTime.of(9, 0)))
    }

    @Test
    fun keepsWallClockTimeAcrossDaylightSavingEnd() {
        // NZ daylight saving ends 2027-04-04 03:00 (+13:00 -> +12:00): 09:00 stays 09:00, 25 hours later.
        val next = nextOccurrence(at("2027-04-03T10:00"), LocalTime.of(9, 0))
        assertEquals(LocalDateTime.parse("2027-04-04T09:00"), next.toLocalDateTime())
        assertEquals("+12:00", next.offset.toString())
    }
}
