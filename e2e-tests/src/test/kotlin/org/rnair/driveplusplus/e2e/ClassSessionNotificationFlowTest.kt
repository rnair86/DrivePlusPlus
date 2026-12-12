package org.rnair.driveplusplus.e2e

import com.fasterxml.jackson.databind.JsonNode
import org.junit.jupiter.api.Test

class ClassSessionNotificationFlowTest {
    @Test
    fun aScheduledSessionNotifiesTheStudentAndInstructorOnce() {
        E2e.begin()
        val token = E2e.login()
        val school = E2e.school(token)
        E2e.enroll(token, school.studentId, school.batchId)
        E2e.scheduleSession(token, school.batchId)

        E2e.eventually {
            val student = E2e.notifications(token, school.studentId, "CLASS_SESSION_SCHEDULED")
            val instructor = E2e.notifications(token, school.instructorId, "CLASS_SESSION_SCHEDULED")
            val studentIds = sentIds(student)
            val instructorIds = sentIds(instructor)
            if (studentIds.size != 1 || instructorIds.size != 1 || studentIds != instructorIds) {
                throw AssertionError("HTTP 200 student=$student instructor=$instructor")
            }
        }
    }

    private fun sentIds(rows: JsonNode): List<String> =
        rows
            .filter { it.path("status").asText() == "SENT" }
            .map { it.path("sourceEventId").asText() }
            .filter { it.isNotBlank() }
}
