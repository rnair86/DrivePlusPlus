package org.rnair.driveplusplus.notificationservice.infrastructure.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.ZoneId

class SchoolTimeZoneProducerTest {
    @Test
    fun anIanaZoneIsAccepted() {
        assertEquals(ZoneId.of("America/New_York"), SchoolTimeZoneProducer("America/New_York").schoolTimeZone())
    }

    @Test
    fun aFixedOffsetIsRejected() {
        assertThrows<IllegalArgumentException> { SchoolTimeZoneProducer("+05:00") }
    }
}
