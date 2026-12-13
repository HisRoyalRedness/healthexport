package nz.home.healthexport.core

import java.time.LocalTime
import java.time.ZonedDateTime

/** The next time the local wall clock shows [at], strictly after [now]. Daylight saving doesn't shift it. */
fun nextOccurrence(now: ZonedDateTime, at: LocalTime): ZonedDateTime {
    val today = now.toLocalDate().atTime(at).atZone(now.zone)
    return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(at).atZone(now.zone)
}
