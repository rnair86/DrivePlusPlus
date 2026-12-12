package org.rnair.driveplusplus.e2e

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

object E2e {
    private val mapper = jacksonObjectMapper()
    private val client =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build()

    val userUrl: String = url("e2e.userUrl", "http://localhost:8080")
    val courseUrl: String = url("e2e.courseUrl", "http://localhost:8081")
    val paymentUrl: String = url("e2e.paymentUrl", "http://localhost:8084")
    val notificationUrl: String = url("e2e.notificationUrl", "http://localhost:8086")
    val adminEmail: String = System.getProperty("e2e.adminEmail").orEmpty()
    val adminPassword: String = System.getProperty("e2e.adminPassword").orEmpty()

    fun login(): String {
        require(adminEmail.isNotBlank() && adminPassword.isNotBlank()) {
            "Pass -Pe2e.adminEmail and -Pe2e.adminPassword for an admin on this database."
        }
        val response =
            send(
                "POST",
                "$userUrl/api/v1/auth/login",
                null,
                obj {
                    put("email", adminEmail)
                    put("password", adminPassword)
                },
            )
        if (response.status != 200) throw HttpFailure(response)
        return mapper.readTree(response.body).path("token").asText()
    }

    fun createStudent(
        token: String,
        suffix: String,
    ): String =
        createdId(
            send(
                "POST",
                "$userUrl/api/v1/students",
                token,
                person(suffix, "student", "Stu"),
            ),
            "userId",
        )

    fun createInstructor(
        token: String,
        suffix: String,
    ): String =
        createdId(
            send(
                "POST",
                "$userUrl/api/v1/instructors",
                token,
                obj {
                    put("email", "instructor-$suffix@example.test")
                    put("password", "e2e-pass-1")
                    put("firstName", "Inst$suffix")
                    put("lastName", "Ructor$suffix")
                    putNull("phone")
                    putNull("licenseCertNumber")
                    put("yearsExperience", 3)
                    putArray("specialties").add("theory")
                    putNull("vehicleAssigned")
                },
            ),
            "userId",
        )

    fun createCourse(
        token: String,
        suffix: String,
    ): String =
        createdId(
            send(
                "POST",
                "$courseUrl/api/v1/courses",
                token,
                obj {
                    put("title", "Theory $suffix")
                    put("description", "End-to-end theory $suffix")
                    put("courseType", "THEORY")
                    put("durationHours", 12)
                    put("price", "100.00")
                },
            ),
            "id",
        )

    fun createBatch(
        token: String,
        courseId: String,
        instructorId: String,
    ): String =
        createdId(
            send(
                "POST",
                "$courseUrl/api/v1/batches",
                token,
                obj {
                    put("courseId", courseId)
                    put("instructorId", instructorId)
                    put("startDate", "2027-03-01")
                    put("endDate", "2027-04-01")
                    put("capacity", 8)
                },
            ),
            "id",
        )

    fun enroll(
        token: String,
        studentId: String,
        batchId: String,
    ): String =
        createdId(
            send(
                "POST",
                "$courseUrl/api/v1/enrollments",
                token,
                obj {
                    put("studentId", studentId)
                    put("batchId", batchId)
                },
            ),
            "id",
        )

    fun scheduleSession(
        token: String,
        batchId: String,
    ) {
        val response =
            send(
                "POST",
                "$courseUrl/api/v1/batches/$batchId/sessions",
                token,
                obj {
                    put("sessionDate", "2027-03-10")
                    put("startTime", "09:00:00")
                    put("endTime", "11:00:00")
                    put("location", "Room 1")
                },
            )
        if (response.status != 201) throw HttpFailure(response)
    }

    fun school(token: String): School {
        val suffix = suffix()
        val instructorId = createInstructor(token, suffix)
        val studentId = createStudent(token, suffix)
        val courseId = createCourse(token, suffix)
        val batchId = createBatch(token, courseId, instructorId)
        return School(studentId, instructorId, courseId, batchId)
    }

    fun notifications(
        token: String,
        userId: String,
        eventType: String,
    ): JsonNode {
        val response =
            send(
                "GET",
                "$notificationUrl/api/v1/notifications?userId=$userId&eventType=$eventType",
                token,
                null,
            )
        if (response.status != 200) throw HttpFailure(response)
        return mapper.readTree(response.body)
    }

    fun invoices(
        token: String,
        studentId: String,
    ): JsonNode {
        val response = send("GET", "$paymentUrl/api/v1/invoices?studentId=$studentId", token, null)
        if (response.status != 200) throw HttpFailure(response)
        return mapper.readTree(response.body)
    }

    fun eventually(check: () -> Unit) {
        val deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos()
        var last = "no attempt"
        while (true) {
            try {
                check()
                return
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } catch (e: Exception) {
                last = e.message ?: e.toString()
            } catch (e: AssertionError) {
                last = e.message ?: e.toString()
            }
            if (System.nanoTime() >= deadline) throw AssertionError(last)
            Thread.sleep(500)
        }
    }

    fun suffix(): String = UUID.randomUUID().toString().substring(0, 8)

    private fun person(
        suffix: String,
        role: String,
        first: String,
    ): ObjectNode =
        obj {
            put("email", "$role-$suffix@example.test")
            put("password", "e2e-pass-1")
            put("firstName", "$first$suffix")
            put("lastName", "E2e$suffix")
            putNull("phone")
            put("dateOfBirth", "2000-01-15")
            put("guardianContact", "guardian-$suffix@example.test")
        }

    private fun createdId(
        response: HttpResult,
        field: String,
    ): String {
        if (response.status != 201) throw HttpFailure(response)
        val id = mapper.readTree(response.body).path(field).asText()
        if (id.isBlank()) throw HttpFailure(response)
        return id
    }

    private fun send(
        method: String,
        url: String,
        token: String?,
        body: ObjectNode?,
    ): HttpResult {
        val request =
            HttpRequest
                .newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
        if (token != null) request.header("Authorization", "Bearer $token")
        val publisher =
            if (body == null) {
                HttpRequest.BodyPublishers.noBody()
            } else {
                request.header("Content-Type", "application/json")
                HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))
            }
        val response = client.send(request.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString())
        return HttpResult(response.statusCode(), response.body())
    }

    private fun obj(fill: ObjectNode.() -> Unit): ObjectNode = mapper.createObjectNode().apply(fill)

    private fun url(
        name: String,
        default: String,
    ): String = System.getProperty(name)?.ifBlank { null } ?: default

    data class School(
        val studentId: String,
        val instructorId: String,
        val courseId: String,
        val batchId: String,
    )

    private class HttpFailure(
        response: HttpResult,
    ) : RuntimeException("HTTP ${response.status} ${response.body}")

    private data class HttpResult(
        val status: Int,
        val body: String,
    )
}
