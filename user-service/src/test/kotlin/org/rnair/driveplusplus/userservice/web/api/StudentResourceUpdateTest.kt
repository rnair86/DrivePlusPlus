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
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfile
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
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
    lateinit var updateStudentProfile: UpdateStudentProfile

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
    fun adminChangeDuringAStudentSaveIsNotReverted() {
        val (account, _) = fixtures.createStudent().also { createdUserIds += it.first.id.value }

        updateOverlappedByAdmin(
            account.id.value,
            change = { it.copy(phone = "555-4321") },
            adminBody = """{"firstName":"Alex","lastName":"Rivera","phone":"555-4321","licenseStage":"FULL"}""",
        )

        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals("555-4321", stored.phone)
        assertEquals(LicenseStage.FULL, stored.licenseStage)
    }

    @Test
    fun overlappingSavesCannotLeaveAMinorWithoutAGuardianContact() {
        val (account, _) =
            fixtures.createStudent(guardianContact = "parent@example.com").also { createdUserIds += it.first.id.value }
        val minorBirthDate = LocalDate.now().minusYears(16)

        updateOverlappedByAdmin(
            account.id.value,
            change = { it.copy(guardianContact = null) },
            adminBody =
                """{"firstName":"Alex","lastName":"Rivera","guardianContact":"parent@example.com",""" +
                    """"dateOfBirth":"$minorBirthDate"}""",
        )

        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals(minorBirthDate, stored.dateOfBirth)
        assertEquals("parent@example.com", stored.guardianContact)
    }

    /**
     * Runs [change] as one update and sends the admin's request while that update holds the profile.
     * The update only saves once the database reports the admin request as waiting on it.
     */
    private fun updateOverlappedByAdmin(
        studentId: UUID,
        change: (StudentProfile) -> StudentProfile,
        adminBody: String,
    ) {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        // Signed here: the background thread has no access to the signing key.
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        lateinit var adminRequest: CompletableFuture<Int>

        updateStudentProfile.execute(UserId(studentId)) { stored ->
            val holder = (entityManager.createNativeQuery("select pg_backend_pid()").singleResult as Number).toInt()
            adminRequest =
                CompletableFuture.supplyAsync {
                    given()
                        .auth()
                        .oauth2(adminToken)
                        .contentType(ContentType.JSON)
                        .body(adminBody)
                        .`when`()
                        .put("/api/v1/students/$studentId")
                        .statusCode()
                }
            awaitBlockedBy(holder, adminRequest)
            change(stored)
        }

        assertEquals(200, adminRequest.get(10, TimeUnit.SECONDS))
    }

    private fun awaitBlockedBy(
        holder: Int,
        request: CompletableFuture<Int>,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!isBlockingAnother(holder)) {
            assertFalse(request.isDone, "The admin request did not wait for the update in progress")
            check(System.nanoTime() < deadline) { "The admin request never reached the profile row" }
            Thread.sleep(20)
        }
    }

    // A new transaction each time: pg_stat_activity is a snapshot within one transaction.
    private fun isBlockingAnother(holder: Int): Boolean =
        QuarkusTransaction.requiringNew().call {
            val waiting =
                entityManager
                    .createNativeQuery("select count(*) from pg_stat_activity where :holder = any(pg_blocking_pids(pid))")
                    .setParameter("holder", holder)
                    .singleResult as Number
            waiting.toLong() > 0
        }
}
