package org.rnair.driveplusplus.userservice.web.providers

import com.rnair.drivingplusplus.commons.error.BaseExceptionMapper
import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.ws.rs.WebApplicationException
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.exceptions.EmailAlreadyRegisteredException
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.UserId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

@QuarkusTest
class ExceptionMappingTest {
    @Test
    fun loginWithInvalidCredentialsReturns422ProblemDetail() {
        given()
            .contentType(ContentType.JSON)
            .body("""{"email":"nobody@example.com","password":"x"}""")
            .`when`()
            .post("/api/v1/auth/login")
            .then()
            .statusCode(422)
            .body("type", equalTo("urn:dpp:invalid-credentials"))
            .body("title", equalTo("Error"))
            .body("status", equalTo(422))
            .body("detail", equalTo("Invalid email or password"))
    }

    @Test
    fun loginWithTextPlainContentTypeReturns415() {
        given()
            .contentType("text/plain")
            .body("hello")
            .`when`()
            .post("/api/v1/auth/login")
            .then()
            .statusCode(415)
    }

    @Test
    fun loginWithMalformedJsonReturns400() {
        given()
            .contentType(ContentType.JSON)
            .body("{bad")
            .`when`()
            .post("/api/v1/auth/login")
            .then()
            .statusCode(400)
    }

    @Test
    fun mapsDomainAndUnexpectedExceptionsToExpectedStatuses() {
        val mapper = IdentityExceptionMapper()
        val id = UUID.randomUUID()

        val notFound = mapper.toResponse(UserNotFoundException(UserId(id)))
        assertEquals(404, notFound.status)
        assertEquals(
            ProblemDetail(type = "urn:dpp:user-not-found", title = "Error", status = 404, detail = "User not found: $id"),
            notFound.entity,
        )

        val conflict = mapper.toResponse(EmailAlreadyRegisteredException("dup@example.com"))
        assertEquals(409, conflict.status)
        assertEquals(
            ProblemDetail(
                type = "urn:dpp:email-already-registered",
                title = "Error",
                status = 409,
                detail = "Email already registered: dup@example.com",
            ),
            conflict.entity,
        )

        val validation = mapper.toResponse(InvalidCredentialsException())
        assertEquals(422, validation.status)
        assertEquals(
            ProblemDetail(type = "urn:dpp:invalid-credentials", title = "Error", status = 422, detail = "Invalid email or password"),
            validation.entity,
        )

        val unexpected = mapper.toResponse(IllegalStateException("internal failure"))
        assertEquals(500, unexpected.status)
        assertEquals(ProblemDetail(title = "Error", status = 500, detail = "Unexpected error"), unexpected.entity)
    }

    @Test
    fun logsUnexpectedExceptionsAtSevereAndDoesNotLogDomainExceptions() {
        val records = CopyOnWriteArrayList<LogRecord>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record
                }

                override fun flush() = Unit

                override fun close() = Unit
            }
        val rootLogger = Logger.getLogger("")
        rootLogger.addHandler(handler)
        try {
            val mapper = IdentityExceptionMapper()
            val failure = IllegalStateException("internal failure")
            val response = mapper.toResponse(failure)

            assertEquals(500, response.status)
            assertEquals(ProblemDetail(title = "Error", status = 500, detail = "Unexpected error"), response.entity)

            val fallbackLogs = records.filter { it.loggerName == BaseExceptionMapper::class.java.name }
            assertEquals(1, fallbackLogs.size)
            assertEquals(Level.SEVERE, fallbackLogs.single().level)
            assertSame(failure, fallbackLogs.single().thrown)

            records.clear()
            mapper.toResponse(UserNotFoundException(UserId(UUID.randomUUID())))
            mapper.toResponse(EmailAlreadyRegisteredException("dup@example.com"))
            mapper.toResponse(InvalidCredentialsException())
            mapper.toResponse(WebApplicationException(400))

            assertTrue(records.none { it.loggerName == BaseExceptionMapper::class.java.name })
        } finally {
            rootLogger.removeHandler(handler)
        }
    }
}
