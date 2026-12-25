package org.rnair.driveplusplus.userservice.web.api

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import org.rnair.driveplusplus.userservice.core.model.UserRole
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** PUT /api/v1/students/{id}. */
@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class StudentResourceUpdateTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    @Inject
    lateinit var entityManager: EntityManager

    private val createdUserIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        fixtures.deleteUsers(createdUserIds, emptyList())
        createdUserIds.clear()
    }

    @Test
    fun adminCannotUpdateLegacyMinorWithoutGuardianContact() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        val (account, beforeProfile) =
            fixtures
                .createStudent(
                    firstName = "Legacy",
                    lastName = "Minor",
                    dateOfBirth = LocalDate.now().minusYears(17),
                    guardianContact = null,
                ).also { createdUserIds += it.first.id.value }

        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Changed","lastName":"Minor","phone":"555-0100","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(422)
            .body("detail", equalTo("Guardian contact is required for students under 18"))

        assertEquals(beforeProfile, fixtures.findStudent(account.id.value))
    }

    @Test
    fun studentCannotUpdateOwnProfileWhenMinorAndGuardianContactMissing() {
        val (account, beforeProfile) =
            fixtures
                .createStudent(
                    firstName = "Self",
                    lastName = "Minor",
                    dateOfBirth = LocalDate.now().minusYears(16),
                    guardianContact = null,
                ).also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.STUDENT)

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"SelfUpdated","lastName":"Minor","phone":"555-0200","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(422)
            .body("detail", equalTo("Guardian contact is required for students under 18"))

        assertEquals(beforeProfile, fixtures.findStudent(account.id.value))
    }

    @Test
    fun minorCanUpdateProfileWhenGuardianContactIsSupplied() {
        val (account, _) =
            fixtures
                .createStudent(
                    firstName = "Young",
                    lastName = "Driver",
                    dateOfBirth = LocalDate.now().minusYears(17),
                    guardianContact = null,
                ).also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.STUDENT)

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(
                """{"firstName":"YoungUpdated","lastName":"Driver","phone":"555-0300","guardianContact":"parent@example.com"}""",
            ).`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("YoungUpdated"))

        val afterProfile = fixtures.findStudent(account.id.value)!!
        assertEquals("YoungUpdated", afterProfile.firstName)
        assertEquals("parent@example.com", afterProfile.guardianContact)
    }

    @Test
    fun adminChangesStudentBirthDateAndLicenseStage() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, _) = fixtures.createStudent().also { createdUserIds += it.first.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Alex","lastName":"Rivera","dateOfBirth":"1998-03-04","licenseStage":"FULL"}""")
            .`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("dateOfBirth", equalTo("1998-03-04"))
            .body("licenseStage", equalTo("FULL"))

        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals(LocalDate.of(1998, 3, 4), stored.dateOfBirth)
        assertEquals(LicenseStage.FULL, stored.licenseStage)
    }

    @Test
    fun studentSendingADifferentBirthDateOrLicenseStageGets403AndNothingChanges() {
        val (account, before) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.STUDENT)

        listOf(""""dateOfBirth":"1998-03-04"""", """"licenseStage":"FULL"""").forEach { field ->
            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body("""{"firstName":"Tampered","lastName":"Rivera",$field}""")
                .`when`()
                .put("/api/v1/students/${account.id.value}")
                .then()
                .statusCode(403)
        }

        assertEquals(before, fixtures.findStudent(account.id.value))
    }

    @Test
    fun studentCanSendBackTheStoredBirthDateAndLicenseStage() {
        val (account, before) = fixtures.createStudent().also { createdUserIds += it.first.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(account.id.value, UserRole.STUDENT))
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Renamed","lastName":"Rivera","dateOfBirth":"2000-05-10","licenseStage":"LEARNER"}""")
            .`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("Renamed"))

        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals(before.dateOfBirth, stored.dateOfBirth)
        assertEquals(before.licenseStage, stored.licenseStage)
    }

    @Test
    fun birthDateThatMakesTheStudentAMinorNeedsAGuardianContact() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, before) = fixtures.createStudent().also { createdUserIds += it.first.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Alex","lastName":"Rivera","dateOfBirth":"${LocalDate.now().minusYears(16)}"}""")
            .`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(422)
            .body("type", equalTo("urn:dpp:minor-missing-guardian"))

        assertEquals(before, fixtures.findStudent(account.id.value))
    }

    @Test
    fun studentUpdateQueuedBehindAnAdminChangeDoesNotRevertIt() {
        val (account, _) = fixtures.createStudent().also { createdUserIds += it.first.id.value }

        val (adminStatus, studentStatus) =
            adminThenStudentWhileTheProfileIsHeld(
                account.id.value,
                adminBody = """{"firstName":"Alex","lastName":"Rivera","licenseStage":"FULL"}""",
                studentBody = """{"firstName":"Alex","lastName":"Rivera","phone":"555-4321"}""",
            )

        assertEquals(200, adminStatus)
        assertEquals(200, studentStatus)
        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals("555-4321", stored.phone)
        assertEquals(LicenseStage.FULL, stored.licenseStage)
    }

    @Test
    fun overlappingUpdatesCannotLeaveAMinorWithoutAGuardianContact() {
        val (account, _) =
            fixtures.createStudent(guardianContact = "parent@example.com").also { createdUserIds += it.first.id.value }
        val minorBirthDate = LocalDate.now().minusYears(16)

        val (adminStatus, studentStatus) =
            adminThenStudentWhileTheProfileIsHeld(
                account.id.value,
                adminBody =
                    """{"firstName":"Alex","lastName":"Rivera","guardianContact":"parent@example.com",""" +
                        """"dateOfBirth":"$minorBirthDate"}""",
                studentBody = """{"firstName":"Alex","lastName":"Rivera","guardianContact":null}""",
            )

        assertEquals(200, adminStatus)
        assertEquals(422, studentStatus)
        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals(minorBirthDate, stored.dateOfBirth)
        assertEquals("parent@example.com", stored.guardianContact)
    }

    /**
     * Holds the profile row, queues the admin's update and then the student's behind it, and lets go.
     * Returns both status codes. Each request is only sent on once the database reports the last one waiting.
     */
    private fun adminThenStudentWhileTheProfileIsHeld(
        studentId: UUID,
        adminBody: String,
        studentBody: String,
    ): Pair<Int, Int> {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        // Signed here: the background threads have no access to the signing key.
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        val studentToken = TestJwtTokens.tokenFor(studentId, UserRole.STUDENT)

        fun put(
            token: String,
            body: String,
        ): CompletableFuture<Int> =
            CompletableFuture.supplyAsync {
                given()
                    .auth()
                    .oauth2(token)
                    .contentType(ContentType.JSON)
                    .body(body)
                    .`when`()
                    .put("/api/v1/students/$studentId")
                    .statusCode()
            }

        lateinit var adminRequest: CompletableFuture<Int>
        lateinit var studentRequest: CompletableFuture<Int>

        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery("select user_id from student_profiles where user_id = :id for update")
                .setParameter("id", studentId)
                .singleResult
            val holder = (entityManager.createNativeQuery("select pg_backend_pid()").singleResult as Number).toInt()
            adminRequest = put(adminToken, adminBody)
            awaitQueued(holder, 1, adminRequest)
            studentRequest = put(studentToken, studentBody)
            awaitQueued(holder, 2, studentRequest)
        }

        return adminRequest.get(10, TimeUnit.SECONDS) to studentRequest.get(10, TimeUnit.SECONDS)
    }

    private fun awaitQueued(
        holder: Int,
        expected: Long,
        request: CompletableFuture<Int>,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (queuedBehind(holder) < expected) {
            assertFalse(request.isDone, "The request did not wait for the profile row")
            check(System.nanoTime() < deadline) { "The request never reached the profile row" }
            Thread.sleep(20)
        }
    }

    // Counts direct and indirect waiters. A new transaction each time: pg_stat_activity is a snapshot within one.
    private fun queuedBehind(holder: Int): Long =
        QuarkusTransaction.requiringNew().call {
            val waiting =
                entityManager
                    .createNativeQuery(
                        """
                        with recursive waiting(pid) as (
                            select pid from pg_stat_activity where :holder = any(pg_blocking_pids(pid))
                            union
                            select a.pid from pg_stat_activity a join waiting w on w.pid = any(pg_blocking_pids(a.pid))
                        )
                        select count(*) from waiting
                        """.trimIndent(),
                    ).setParameter("holder", holder)
                    .singleResult as Number
            waiting.toLong()
        }
}
