package org.rnair.driveplusplus.notificationservice.core.models

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class QuietHoursCalculatorTest {
    private val zone: ZoneId = ZoneId.of("America/New_York")

    private fun nextAllowed(
        nowIso: String,
        start: LocalTime?,
        end: LocalTime?,
    ) = QuietHoursCalculator.nextAllowedSendTime(Instant.parse(nowIso), zone, start, end)

    @Test
    fun noWindowMeansAllowedNow() {
        assertNull(nextAllowed("2026-06-01T16:00:00Z", null, LocalTime.of(7, 0)))
        assertNull(nextAllowed("2026-06-01T16:00:00Z", LocalTime.of(22, 0), null))
        assertNull(nextAllowed("2026-06-01T16:00:00Z", null, null))
        assertNull(nextAllowed("2026-06-01T11:00:00Z", LocalTime.of(7, 0), LocalTime.of(7, 0)))
        assertNull(nextAllowed("2026-06-01T07:00:00Z", LocalTime.of(7, 0), LocalTime.of(7, 0)))
    }

    @Test
    fun sameDayWindowDefersUntilItsEnd() {
        val start = LocalTime.of(13, 0)
        val end = LocalTime.of(14, 0)
        assertNull(nextAllowed("2026-06-01T16:00:00Z", start, end)) // 12:00 EDT, before the window
        assertEquals(Instant.parse("2026-06-01T18:00:00Z"), nextAllowed("2026-06-01T17:00:00Z", start, end)) // 13:00 EDT
        assertEquals(Instant.parse("2026-06-01T18:00:00Z"), nextAllowed("2026-06-01T17:30:00Z", start, end)) // 13:30 EDT
        assertNull(nextAllowed("2026-06-01T18:00:00Z", start, end)) // 14:00 EDT, window is [start, end)
    }

    @Test
    fun overnightWindowDefersUntilMorningEnd() {
        val start = LocalTime.of(22, 0)
        val end = LocalTime.of(7, 0)
        assertNull(nextAllowed("2026-06-02T01:00:00Z", start, end)) // 21:00 EDT, before the window
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), nextAllowed("2026-06-02T03:00:00Z", start, end)) // 23:00 EDT
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), nextAllowed("2026-06-02T07:00:00Z", start, end)) // 03:00 EDT
        assertNull(nextAllowed("2026-06-02T11:00:00Z", start, end)) // 07:00 EDT
        assertNull(nextAllowed("2026-06-02T16:00:00Z", start, end)) // 12:00 EDT
    }

    @Test
    fun springForwardEndInsideTheGapResolvesForward() {
        // 2026-03-08: clocks jump 02:00 EST to 03:00 EDT; 02:30 does not exist.
        val end = nextAllowed("2026-03-08T06:00:00Z", LocalTime.of(0, 0), LocalTime.of(2, 30)) // 01:00 EST
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), end) // 03:30 EDT
    }

    @Test
    fun springForwardOvernightWindowEndsInDaylightTime() {
        val end = nextAllowed("2026-03-08T06:30:00Z", LocalTime.of(22, 0), LocalTime.of(7, 0)) // 01:30 EST
        assertEquals(Instant.parse("2026-03-08T11:00:00Z"), end) // 07:00 EDT
    }

    @Test
    fun fallBackOvernightWindowEndsInStandardTime() {
        // 2026-11-01: clocks fall back 02:00 EDT to 01:00 EST.
        val end = nextAllowed("2026-11-01T05:30:00Z", LocalTime.of(22, 0), LocalTime.of(7, 0)) // 01:30 EDT (first)
        assertEquals(Instant.parse("2026-11-01T12:00:00Z"), end) // 07:00 EST
    }

    @Test
    fun fallBackEndInTheRepeatedHourUsesTheSecondOccurrenceFromTheFirstPass() {
        // 01:00 EDT is the first 01:00; the window ending 01:30 ends at its second occurrence.
        val end = nextAllowed("2026-11-01T05:00:00Z", LocalTime.of(0, 0), LocalTime.of(1, 30))
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), end) // 01:30 EST (second)
    }

    @Test
    fun fallBackEndInTheRepeatedHourUsesTheSecondOccurrence() {
        // 01:15 EST is the second 01:15; the window ending 01:30 ends at its second occurrence.
        val end = nextAllowed("2026-11-01T06:15:00Z", LocalTime.of(0, 0), LocalTime.of(1, 30))
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), end) // 01:30 EST (second)
    }
}
