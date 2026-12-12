package org.rnair.driveplusplus.notificationservice.core.models

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Quiet hours are school-zone wall-clock times. A window is half-open, [start, end): the end instant
 * itself is allowed. Overnight windows (start after end) wrap past midnight. A missing endpoint or
 * equal endpoints mean no quiet hours. Returns null when sending is allowed at [now], otherwise the
 * next instant at which it is allowed.
 */
object QuietHoursCalculator {
    fun nextAllowedSendTime(
        now: Instant,
        zone: ZoneId,
        start: LocalTime?,
        end: LocalTime?,
    ): Instant? {
        if (start == null || end == null || start == end) return null
        val local = now.atZone(zone)
        val time = local.toLocalTime()
        val endDate =
            when {
                start < end -> if (time >= start && time < end) local.toLocalDate() else return null
                time >= start -> local.toLocalDate().plusDays(1)
                time < end -> local.toLocalDate()
                else -> return null
            }
        val endDateTime = endDate.atTime(end)
        // In a fall-back overlap the end resolves to its second occurrence, so a window that ends
        // inside the repeated hour stays quiet for the whole repeated hour.
        val candidate = endDateTime.atZone(zone).withLaterOffsetAtOverlap()
        return if (candidate.toInstant().isAfter(now)) candidate.toInstant() else null
    }
}
