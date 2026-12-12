package org.rnair.driveplusplus.e2e

import org.junit.jupiter.api.Test

class StudentRegistrationFlowTest {
    @Test
    fun aRegisteredStudentReceivesASentWelcome() {
        E2e.begin()
        val token = E2e.login()
        val userId = E2e.createStudent(token, E2e.suffix())

        E2e.eventually {
            val rows = E2e.notifications(token, userId, "STUDENT_REGISTERED")
            val sent = rows.count { it.path("status").asText() == "SENT" }
            if (sent != 1) throw AssertionError("HTTP 200 $rows")
        }
    }
}
