package org.rnair.driveplusplus.e2e

import org.junit.jupiter.api.Test

class EnrollmentInvoiceFlowTest {
    @Test
    fun enrollmentCreatesAnInvoiceForThatEnrollment() {
        E2e.begin()
        val token = E2e.login()
        val school = E2e.school(token)
        val enrollmentId = E2e.enroll(token, school.studentId, school.batchId)

        E2e.eventually {
            val invoices = E2e.invoices(token, school.studentId)
            val matched = invoices.any { it.path("enrollmentId").asText() == enrollmentId }
            if (!matched) throw AssertionError("HTTP 200 $invoices")
        }
    }
}
