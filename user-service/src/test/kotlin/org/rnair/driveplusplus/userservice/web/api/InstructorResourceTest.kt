package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.GetInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.ListInstructorsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructor
import org.rnair.driveplusplus.userservice.application.usecase.UpdateInstructorProfileUseCase
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.InstructorView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.web.dtos.RegisterInstructorRequest
import org.rnair.driveplusplus.userservice.web.dtos.UpdateInstructorProfileRequest
import java.security.Principal
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class InstructorResourceTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    @Inject
    lateinit var profiles: InstructorProfileRepository

    private val createdUserIds = mutableListOf<UUID>()
    private val createdEmails = mutableListOf<String>()

    @AfterEach
    fun cleanup() {
        fixtures.deleteUsers(createdUserIds, createdEmails)
        createdUserIds.clear()
        createdEmails.clear()
    }

    @Test
    fun registersInstructorAndReturnsCreatedStatusWithResponse() {
        val registerUseCase = mockk<RegisterInstructor>()
        val getUseCase = mockk<GetInstructorUseCase>()
        val profile =
            InstructorProfile(
                userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000005001")),
                firstName = "Riley",
                lastName = "Foster",
                phone = "555-5001",
                licenseCertNumber = "CERT-5001",
                yearsExperience = 8,
                specialties = listOf("highway driving"),
                vehicleAssigned = "CAR-200",
            )
        every { registerUseCase.execute(any()) } returns view(profile)
        val resource = InstructorResource(registerUseCase, getUseCase, mockk(), mockk(), identityMock(setOf("ADMIN")))
        val response =
            resource.register(
                RegisterInstructorRequest(
                    "instructor@example.com",
                    "password",
                    "Riley",
                    "Foster",
                    "555-5001",
                    "CERT-5001",
                    8,
                    listOf("highway driving"),
                    "CAR-200",
                ),
            )
        assertEquals(201, response.status)
    }

    @Test
    fun returnsInstructorProfileWhenGettingById() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000005002")
        val getUseCase = mockk<GetInstructorUseCase>()
        val profile =
            InstructorProfile(
                userId = UserId(userId),
                firstName = "Taylor",
                lastName = "Palmer",
                phone = "555-5002",
                licenseCertNumber = "CERT-5002",
                yearsExperience = 12,
                specialties = listOf("city driving"),
                vehicleAssigned = "CAR-201",
            )
        every { getUseCase.execute(UserId(userId)) } returns view(profile)
        val resource = InstructorResource(mockk(), getUseCase, mockk(), mockk(), identityMock(setOf("INSTRUCTOR"), userId.toString()))
        val response = resource.get(userId)
        assertEquals(userId, response.userId)
        assertEquals("Taylor", response.firstName)
    }

    @Test
    fun throwsWhenGettingNonExistentInstructor() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000005003")
        val getUseCase = mockk<GetInstructorUseCase>()
        every { getUseCase.execute(UserId(userId)) } throws UserNotFoundException(UserId(userId))
        val resource = InstructorResource(mockk(), getUseCase, mockk(), mockk(), identityMock(setOf("ADMIN")))
        assertThrows<UserNotFoundException> {
            resource.get(userId)
        }
    }

    @Test
    fun listsInstructorsWithPaginationParameters() {
        val listUseCase = mockk<ListInstructorsUseCase>()
        val profile =
            InstructorProfile(
                userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000005006")),
                firstName = "Riley",
                lastName = "Chen",
                phone = "555-5006",
                licenseCertNumber = "CERT-5006",
                yearsExperience = 7,
                specialties = listOf("highway"),
                vehicleAssigned = "CAR-206",
            )
        val result = PageResult<InstructorView>(items = listOf(view(profile)), page = 2, size = 15, totalElements = 1)
        every { listUseCase.execute("riley", PageRequest(2, 15)) } returns result
        val resource = InstructorResource(mockk(), mockk(), listUseCase, mockk(), identityMock(setOf("ADMIN")))
        val response = resource.list("riley", 2, 15)
        assertEquals(2, response.page)
        assertEquals(15, response.size)
        assertEquals(1, response.totalElements)
        assertEquals(1, response.items.size)
        val item = response.items.single()
        assertEquals(profile.userId.value, item.userId)
        assertEquals("Riley", item.firstName)
        assertEquals("Chen", item.lastName)
        assertEquals(listOf("highway"), item.specialties)
        verify(exactly = 1) { listUseCase.execute("riley", PageRequest(2, 15)) }
    }

    @Test
    fun listsInstructorsWithDefaultPageAndSizeWhenNotProvided() {
        val listUseCase = mockk<ListInstructorsUseCase>()
        val result = PageResult<InstructorView>(items = emptyList(), page = 0, size = 20, totalElements = 0)
        every { listUseCase.execute(null, PageRequest(0, 20)) } returns result
        val resource = InstructorResource(mockk(), mockk(), listUseCase, mockk(), identityMock(setOf("ADMIN")))
        val response = resource.list(null, null, null)
        assertEquals(0, response.page)
        assertEquals(20, response.size)
        assertEquals(0, response.totalElements)
        assertEquals(emptyList<Any>(), response.items)
        verify(exactly = 1) { listUseCase.execute(null, PageRequest(0, 20)) }
    }

    @Test
    fun updatesInstructorAndReturnsUpdatedResponse() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000005004")
        val getUseCase = mockk<GetInstructorUseCase>()
        val updateUseCase = mockk<UpdateInstructorProfileUseCase>()
        val current = InstructorProfile(UserId(userId), "Jordan", "Bennett", "555-5003", "CERT-5003", 5, listOf("basic"), "CAR-202")
        val updated = InstructorProfile(UserId(userId), "Jordan", "Brooks", "555-5004", "CERT-5003", 5, listOf("advanced"), "CAR-203")
        val request = UpdateInstructorProfileRequest("Jordan", "Brooks", "555-5004", listOf("advanced"), "CAR-203")
        every { getUseCase.execute(UserId(userId)) } returns view(current)
        every { updateUseCase.execute(any()) } returns updated
        val resource = InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("INSTRUCTOR"), userId.toString()))
        val response = resource.update(userId, request)
        assertEquals(userId, response.userId)
        assertEquals("Jordan", response.firstName)
        assertEquals("Brooks", response.lastName)
        verify(exactly = 1) { getUseCase.execute(UserId(userId)) }
        verify(exactly = 1) { updateUseCase.execute(any()) }
    }

    @Test
    fun throwsWhenUpdatingNonExistentInstructor() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000005005")
        val getUseCase = mockk<GetInstructorUseCase>()
        val updateUseCase = mockk<UpdateInstructorProfileUseCase>()
        val request = UpdateInstructorProfileRequest("First", "Last", null, emptyList(), null)
        every { getUseCase.execute(UserId(userId)) } throws UserNotFoundException(UserId(userId))
        val resource = InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("ADMIN")))
        assertThrows<UserNotFoundException> {
            resource.update(userId, request)
        }
        verify(exactly = 0) { updateUseCase.execute(any()) }
    }

    @Test
    fun unitOwnershipChecksRejectNonOwnerAndWrongRoleBeforeUseCaseLookup() {
        val getUseCase = mockk<GetInstructorUseCase>()
        val updateUseCase = mockk<UpdateInstructorProfileUseCase>()
        val targetId = UUID.fromString("00000000-0000-0000-0000-000000005006")
        val otherId = UUID.fromString("00000000-0000-0000-0000-000000005007")
        val request = UpdateInstructorProfileRequest("First", "Last", null, emptyList(), null)

        val otherInstructorResource =
            InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("INSTRUCTOR"), otherId.toString()))
        assertThrows<ForbiddenException> { otherInstructorResource.get(targetId) }
        assertThrows<ForbiddenException> { otherInstructorResource.update(targetId, request) }

        val studentResource =
            InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("STUDENT"), targetId.toString()))
        assertThrows<ForbiddenException> { studentResource.get(targetId) }
        assertThrows<ForbiddenException> { studentResource.update(targetId, request) }

        val nonUuidSubResource =
            InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("INSTRUCTOR"), "not-a-uuid"))
        assertThrows<ForbiddenException> { nonUuidSubResource.get(targetId) }
        assertThrows<ForbiddenException> { nonUuidSubResource.update(targetId, request) }

        val nullSubResource = InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("INSTRUCTOR"), null))
        assertThrows<ForbiddenException> { nullSubResource.get(targetId) }
        assertThrows<ForbiddenException> { nullSubResource.update(targetId, request) }

        val nonJwtPrincipalIdentity =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("INSTRUCTOR")
                every { principal } returns Principal { targetId.toString() }
            }
        val nonJwtResource = InstructorResource(mockk(), getUseCase, mockk(), updateUseCase, nonJwtPrincipalIdentity)
        assertThrows<ForbiddenException> { nonJwtResource.get(targetId) }
        assertThrows<ForbiddenException> { nonJwtResource.update(targetId, request) }

        verify(exactly = 0) { getUseCase.execute(any()) }
        verify(exactly = 0) { updateUseCase.execute(any()) }
    }

    @Test
    fun unauthenticatedRequestsReturn401AndLeaveDataUnchanged() {
        val (_, instructor) = fixtures.createInstructor().also { createdUserIds += it.first.id.value }
        val email = "unauth-instructor-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .contentType(ContentType.JSON)
            .body(registerInstructorPayload(email))
            .`when`()
            .post("/api/v1/instructors")
            .then()
            .statusCode(401)
        assertFalse(fixtures.accountExistsByEmail(email))

        given()
            .`when`()
            .get("/api/v1/instructors")
            .then()
            .statusCode(401)

        given()
            .`when`()
            .get("/api/v1/instructors/${instructor.userId.value}")
            .then()
            .statusCode(401)

        given()
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Changed","lastName":"Name","phone":"000-0000","specialties":["other"],"vehicleAssigned":"CAR-0"}""")
            .`when`()
            .put("/api/v1/instructors/${instructor.userId.value}")
            .then()
            .statusCode(401)
        assertEquals(instructor, fixtures.findInstructor(instructor.userId.value))
    }

    @Test
    fun getByIdReturnsAccountAndProfileFields() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, _) =
            fixtures
                .createInstructor(phone = "555-8000", licenseCertNumber = "CERT-8000", yearsExperience = 9, vehicleAssigned = "CAR-800")
                .also { createdUserIds += it.first.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .`when`()
            .get("/api/v1/instructors/${account.id.value}")
            .then()
            .statusCode(200)
            .body("email", equalTo(account.email))
            .body("status", equalTo("ACTIVE"))
            .body("phone", equalTo("555-8000"))
            .body("licenseCertNumber", equalTo("CERT-8000"))
            .body("yearsExperience", equalTo(9))
            .body("vehicleAssigned", equalTo("CAR-800"))
    }

    private fun listAllInstructors(
        token: String,
        q: String? = null,
    ): List<Map<String, Any?>> {
        val items = mutableListOf<Map<String, Any?>>()
        var page = 0
        var total: Long
        do {
            val body =
                given()
                    .auth()
                    .oauth2(token)
                    .apply { q?.let { queryParam("q", it) } }
                    .queryParam("page", page++)
                    .queryParam("size", 100)
                    .`when`()
                    .get("/api/v1/instructors")
                    .then()
                    .statusCode(200)
                    .extract()
                    .jsonPath()
            val batch = body.getList<Map<String, Any?>>("items")
            items += batch
            total = body.getLong("totalElements")
        } while (batch.isNotEmpty() && items.size < total)
        assertEquals(total, items.size.toLong())
        return items
    }

    @Test
    fun listOrdersByLastNameThenFirstName() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val tag = "zz" + UUID.randomUUID().toString().filter { it.isLetter() }
        val ids =
            listOf("Zed" to "Amy", "Abe" to "Zoe", "Abe" to "Amy").map { (last, first) ->
                val account = fixtures.createInstructor(firstName = first, lastName = tag + last).first
                createdUserIds += account.id.value
                account.id.value.toString()
            }

        val listed = listAllInstructors(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)).map { it["userId"] }

        assertEquals(ids.reversed(), listed.filter { it in ids })
    }

    @Test
    fun listMatchesPartOfTheFullName() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (ana, ben) =
            listOf("Ana" to "Lopez", "Ben" to "Ortiz").map { (first, last) ->
                val account = fixtures.createInstructor(firstName = first, lastName = last).first
                createdUserIds += account.id.value
                account.id.value.toString()
            }

        val listed = listAllInstructors(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN), "ana lo")

        val ids = listed.map { it["userId"] }
        assertTrue(ana in ids)
        assertFalse(ben in ids)
        assertTrue(listed.all { "${it["firstName"]} ${it["lastName"]}".lowercase().contains("ana lo") })
    }

    @Test
    fun listMatchesPercentOnlyAsALiteralCharacter() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (percent, plain) =
            listOf("100%", "Plain").map { first ->
                val account = fixtures.createInstructor(firstName = first, lastName = "Literal").first
                createdUserIds += account.id.value
                account.id.value.toString()
            }

        val listed = listAllInstructors(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN), "%")

        val ids = listed.map { it["userId"] }
        assertTrue(percent in ids)
        assertFalse(plain in ids)
        assertTrue(listed.all { "${it["firstName"]} ${it["lastName"]}".contains("%") })
    }

    @Test
    fun listWithABlankQueryMatchesTheUnfilteredList() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        createdUserIds +=
            fixtures
                .createInstructor()
                .first.id.value
        val token = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        assertEquals(listAllInstructors(token), listAllInstructors(token, "   "))
    }

    @Test
    fun adminCanRegisterListGetAndUpdateAnyInstructor() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        val uniqueTag = UUID.randomUUID().toString().take(8)
        val regEmail = "reg-instructor-$uniqueTag@example.com".also { createdEmails += it }
        val createdId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(adminToken)
                    .contentType(ContentType.JSON)
                    .body(registerInstructorPayload(regEmail, firstName = "Coach$uniqueTag", lastName = "Person"))
                    .`when`()
                    .post("/api/v1/instructors")
                    .then()
                    .statusCode(201)
                    .body("firstName", equalTo("Coach$uniqueTag"))
                    .body("lastName", equalTo("Person"))
                    .body("specialties", equalTo(listOf("highway", "parking")))
                    .extract()
                    .path<String>("userId"),
            )
        createdUserIds += createdId
        assertNotNull(fixtures.findInstructor(createdId))
        val expectedTotal = fixtures.countInstructors()

        val listed = listAllInstructors(adminToken)
        assertEquals(expectedTotal, listed.size.toLong())
        val coach = listed.single { it["firstName"] == "Coach$uniqueTag" }
        assertEquals(createdId.toString(), coach["userId"])
        assertTrue("highway" in (coach["specialties"] as List<*>))
        assertEquals(regEmail, coach["email"])
        assertEquals("ACTIVE", coach["status"])

        given()
            .auth()
            .oauth2(adminToken)
            .`when`()
            .get("/api/v1/instructors/$createdId")
            .then()
            .statusCode(200)
            .body("userId", equalTo(createdId.toString()))
            .body("firstName", equalTo("Coach$uniqueTag"))
            .body("specialties", equalTo(listOf("highway", "parking")))

        val beforeAccount = fixtures.findAccount(createdId)!!
        val beforeProfile = fixtures.findInstructor(createdId)!!

        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body(
                """
                {
                  "firstName": "UpdatedCoach",
                  "lastName": "UpdatedLast",
                  "phone": "555-9999",
                  "specialties": ["defensive"],
                  "vehicleAssigned": "CAR-900"
                }
                """.trimIndent(),
            ).`when`()
            .put("/api/v1/instructors/$createdId")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("UpdatedCoach"))
            .body("lastName", equalTo("UpdatedLast"))
            .body("specialties", equalTo(listOf("defensive")))
            .body("email", equalTo(regEmail))
            .body("status", equalTo("ACTIVE"))

        val afterProfile = fixtures.findInstructor(createdId)!!
        val afterAccount = fixtures.findAccount(createdId)!!
        assertEquals("UpdatedCoach", afterProfile.firstName)
        assertEquals("UpdatedLast", afterProfile.lastName)
        assertEquals("555-9999", afterProfile.phone)
        assertEquals(listOf("defensive"), afterProfile.specialties)
        assertEquals("CAR-900", afterProfile.vehicleAssigned)
        assertEquals(beforeProfile.licenseCertNumber, afterProfile.licenseCertNumber)
        assertEquals(beforeProfile.yearsExperience, afterProfile.yearsExperience)
        assertEquals(beforeAccount.email, afterAccount.email)
        assertEquals(beforeAccount.role, afterAccount.role)
        assertEquals(beforeAccount.status, afterAccount.status)
        assertEquals(beforeAccount.passwordHash, afterAccount.passwordHash)
    }

    private fun putInstructor(
        token: String,
        id: UUID,
        extraFields: String,
    ) = given()
        .auth()
        .oauth2(token)
        .contentType(ContentType.JSON)
        .body("""{"firstName":"Edited","lastName":"Coach","specialties":["city"]$extraFields}""")
        .`when`()
        .put("/api/v1/instructors/$id")
        .then()

    @Test
    fun adminCanChangeLicenseNumberAndExperience() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, _) =
            fixtures
                .createInstructor(licenseCertNumber = "CERT-OLD", yearsExperience = 3)
                .also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        putInstructor(token, account.id.value, ""","licenseCertNumber":"CERT-NEW","yearsExperience":4""")
            .statusCode(200)
            .body("licenseCertNumber", equalTo("CERT-NEW"))
            .body("yearsExperience", equalTo(4))

        val stored = fixtures.findInstructor(account.id.value)!!
        assertEquals("CERT-NEW", stored.licenseCertNumber)
        assertEquals(4, stored.yearsExperience)
    }

    @Test
    fun negativeYearsOfExperienceIsRejected() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, before) = fixtures.createInstructor().also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        putInstructor(token, account.id.value, ""","yearsExperience":-1""")
            .statusCode(422)

        assertEquals(before, fixtures.findInstructor(account.id.value))
    }

    @Test
    fun zeroYearsOfExperienceIsAccepted() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, _) = fixtures.createInstructor(yearsExperience = 3).also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        putInstructor(token, account.id.value, ""","yearsExperience":0""")
            .statusCode(200)
            .body("yearsExperience", equalTo(0))

        assertEquals(0, fixtures.findInstructor(account.id.value)!!.yearsExperience)
    }

    @Test
    fun registeringWithNegativeYearsOfExperienceIsRejected() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val email = "negative-years-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .contentType(ContentType.JSON)
            .body(registerInstructorPayload(email).replace(""""yearsExperience": 7""", """"yearsExperience": -1"""))
            .`when`()
            .post("/api/v1/instructors")
            .then()
            .statusCode(422)

        assertFalse(fixtures.accountExistsByEmail(email))
    }

    @Test
    fun savingAnEditKeepsFieldsChangedSinceTheProfileWasRead() {
        val (account, _) =
            fixtures
                .createInstructor(licenseCertNumber = "CERT-OLD", yearsExperience = 3)
                .also { createdUserIds += it.first.id.value }

        QuarkusTransaction.requiringNew().run {
            val stale = profiles.findViewByUserId(account.id)!!.profile
            QuarkusTransaction.requiringNew().run {
                profiles.save(stale.copy(licenseCertNumber = "CERT-ADMIN", yearsExperience = 9, specialties = listOf("night")))
            }
            val returned = profiles.save(stale.copy(firstName = "Edited"))
            assertEquals("CERT-ADMIN", returned.licenseCertNumber)
            assertEquals(listOf("night"), returned.specialties)
        }

        val stored = fixtures.findInstructor(account.id.value)!!
        assertEquals("Edited", stored.firstName)
        assertEquals("CERT-ADMIN", stored.licenseCertNumber)
        assertEquals(9, stored.yearsExperience)
        assertEquals(listOf("night"), stored.specialties)
    }

    @Test
    fun instructorCannotChangeOwnLicenseNumberOrExperience() {
        val (account, before) =
            fixtures
                .createInstructor(licenseCertNumber = "CERT-OWN", yearsExperience = 3)
                .also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.INSTRUCTOR)

        listOf(""","licenseCertNumber":"CERT-NEW"""", ""","licenseCertNumber":""""", ""","yearsExperience":4""").forEach {
            putInstructor(token, account.id.value, it).statusCode(403)
        }

        assertEquals(before, fixtures.findInstructor(account.id.value))
    }

    @Test
    fun instructorMayResendStoredLicenseNumberAndExperience() {
        val (account, _) =
            fixtures
                .createInstructor(licenseCertNumber = "CERT-OWN", yearsExperience = 3)
                .also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.INSTRUCTOR)

        putInstructor(token, account.id.value, ""","licenseCertNumber":"CERT-OWN","yearsExperience":3""")
            .statusCode(200)
            .body("firstName", equalTo("Edited"))
    }

    @Test
    fun instructorCanGetAndUpdateOwnEditableProfileWithoutChangingProtectedFields() {
        val (account, beforeProfile) =
            fixtures
                .createInstructor(
                    firstName = "Self",
                    lastName = "Instructor",
                    phone = "555-3333",
                    licenseCertNumber = "CERT-9001",
                    yearsExperience = 10,
                    specialties = listOf("city"),
                    vehicleAssigned = "CAR-11",
                ).also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.INSTRUCTOR)

        given()
            .auth()
            .oauth2(token)
            .`when`()
            .get("/api/v1/instructors/${account.id.value}")
            .then()
            .statusCode(200)
            .body("userId", equalTo(account.id.value.toString()))
            .body("firstName", equalTo("Self"))
            .body("lastName", equalTo("Instructor"))
            .body("specialties", equalTo(listOf("city")))

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(
                """
                {
                  "firstName": "SelfUpdated",
                  "lastName": "InstructorUpdated",
                  "phone": "555-4444",
                  "specialties": ["city", "night"],
                  "vehicleAssigned": "CAR-22",
                  "email": "hijack@example.com",
                  "password": "hijack-password",
                  "role": "ADMIN",
                  "status": "SUSPENDED"
                }
                """.trimIndent(),
            ).`when`()
            .put("/api/v1/instructors/${account.id.value}")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("SelfUpdated"))
            .body("lastName", equalTo("InstructorUpdated"))
            .body("specialties", equalTo(listOf("city", "night")))

        val afterProfile = fixtures.findInstructor(account.id.value)!!
        val afterAccount = fixtures.findAccount(account.id.value)!!
        assertEquals("SelfUpdated", afterProfile.firstName)
        assertEquals("InstructorUpdated", afterProfile.lastName)
        assertEquals("555-4444", afterProfile.phone)
        assertEquals(listOf("city", "night"), afterProfile.specialties)
        assertEquals("CAR-22", afterProfile.vehicleAssigned)
        assertEquals(beforeProfile.licenseCertNumber, afterProfile.licenseCertNumber)
        assertEquals(beforeProfile.yearsExperience, afterProfile.yearsExperience)
        assertEquals(account.email, afterAccount.email)
        assertEquals(UserRole.INSTRUCTOR, afterAccount.role)
        assertEquals(AccountStatus.ACTIVE, afterAccount.status)
        assertEquals(account.passwordHash, afterAccount.passwordHash)
    }

    @Test
    fun instructorReceives403ForDirectoryRegistrationOtherUsersAndBadSubjects() {
        val (caller, callerProfile) = fixtures.createInstructor().also { createdUserIds += it.first.id.value }
        val (_, other) = fixtures.createInstructor(firstName = "Other", lastName = "Coach").also { createdUserIds += it.first.id.value }
        val callerToken = TestJwtTokens.tokenFor(caller.id.value, UserRole.INSTRUCTOR)
        val blockedEmail = "blocked-instructor-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(callerToken)
            .contentType(ContentType.JSON)
            .body(registerInstructorPayload(blockedEmail))
            .`when`()
            .post("/api/v1/instructors")
            .then()
            .statusCode(403)
        assertFalse(fixtures.accountExistsByEmail(blockedEmail))

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/instructors")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/instructors/${other.userId.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/instructors/${UUID.randomUUID()}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","specialties":["hack"],"vehicleAssigned":null}""")
            .`when`()
            .put("/api/v1/instructors/${other.userId.value}")
            .then()
            .statusCode(403)
        assertEquals(other, fixtures.findInstructor(other.userId.value))

        val nonUuidToken = TestJwtTokens.tokenWithRawSubject("not-a-uuid", setOf("INSTRUCTOR"))
        given()
            .auth()
            .oauth2(nonUuidToken)
            .`when`()
            .get("/api/v1/instructors/${caller.id.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(nonUuidToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","specialties":["hack"],"vehicleAssigned":null}""")
            .`when`()
            .put("/api/v1/instructors/${caller.id.value}")
            .then()
            .statusCode(403)
        assertEquals(callerProfile, fixtures.findInstructor(caller.id.value))

        val missingSubToken = TestJwtTokens.tokenWithRawSubject(null, setOf("INSTRUCTOR"))
        given()
            .auth()
            .oauth2(missingSubToken)
            .`when`()
            .get("/api/v1/instructors/${caller.id.value}")
            .then()
            .statusCode(401)
    }

    @Test
    fun instructorUpdateWithoutSpecialtiesIsRejectedAndLeavesSpecialtiesUnchanged() {
        val (account, beforeProfile) =
            fixtures
                .createInstructor(specialties = listOf("city", "highway"))
                .also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.INSTRUCTOR)

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(
                """
                {
                  "firstName": "Changed",
                  "lastName": "Name",
                  "phone": "555-0000",
                  "vehicleAssigned": "CAR-99"
                }
                """.trimIndent(),
            ).`when`()
            .put("/api/v1/instructors/${account.id.value}")
            .then()
            .statusCode(400)

        assertEquals(beforeProfile, fixtures.findInstructor(account.id.value))
    }

    @Test
    fun instructorUpdateWithEmptySpecialtiesClearsSpecialtiesList() {
        val (account, _) =
            fixtures
                .createInstructor(specialties = listOf("city", "highway"))
                .also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.INSTRUCTOR)

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(
                """
                {
                  "firstName": "Cleared",
                  "lastName": "Specialties",
                  "phone": "555-0001",
                  "specialties": [],
                  "vehicleAssigned": "CAR-88"
                }
                """.trimIndent(),
            ).`when`()
            .put("/api/v1/instructors/${account.id.value}")
            .then()
            .statusCode(200)
            .body("specialties", equalTo(emptyList<String>()))

        val updated = fixtures.findInstructor(account.id.value)!!
        assertEquals(emptyList<String>(), updated.specialties)
        assertEquals("Cleared", updated.firstName)
    }

    @Test
    fun studentReceives403ForAllInstructorRoutesAndLeavesDataUnchanged() {
        val (student, studentProfile) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val (_, instructor) = fixtures.createInstructor().also { createdUserIds += it.first.id.value }
        val studentToken = TestJwtTokens.tokenFor(student.id.value, UserRole.STUDENT)
        val blockedEmail = "student-blocked-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(studentToken)
            .contentType(ContentType.JSON)
            .body(registerInstructorPayload(blockedEmail))
            .`when`()
            .post("/api/v1/instructors")
            .then()
            .statusCode(403)
        assertFalse(fixtures.accountExistsByEmail(blockedEmail))

        given()
            .auth()
            .oauth2(studentToken)
            .queryParam("q", "test")
            .`when`()
            .get("/api/v1/instructors")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(studentToken)
            .`when`()
            .get("/api/v1/instructors/${instructor.userId.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(studentToken)
            .`when`()
            .get("/api/v1/instructors/${student.id.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(studentToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","specialties":["hack"],"vehicleAssigned":null}""")
            .`when`()
            .put("/api/v1/instructors/${instructor.userId.value}")
            .then()
            .statusCode(403)
        assertEquals(instructor, fixtures.findInstructor(instructor.userId.value))

        given()
            .auth()
            .oauth2(studentToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","specialties":["hack"],"vehicleAssigned":null}""")
            .`when`()
            .put("/api/v1/instructors/${student.id.value}")
            .then()
            .statusCode(403)
        assertNull(fixtures.findInstructor(student.id.value))
        assertEquals(studentProfile, fixtures.findStudent(student.id.value))
    }

    private fun view(profile: InstructorProfile) = InstructorView(profile, "instructor@example.com", AccountStatus.ACTIVE)

    private fun identityMock(
        roles: Set<String>,
        subject: String? = null,
    ): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk {
            every { this@mockk.roles } returns roles
            every { this@mockk.principal } returns principalJwt
        }
    }

    private fun registerInstructorPayload(
        email: String,
        firstName: String = "Test",
        lastName: String = "Instructor",
    ): String =
        """
        {
          "email": "$email",
          "password": "password123",
          "firstName": "$firstName",
          "lastName": "$lastName",
          "phone": "555-7000",
          "licenseCertNumber": "CERT-7000",
          "yearsExperience": 7,
          "specialties": ["highway", "parking"],
          "vehicleAssigned": "CAR-700"
        }
        """.trimIndent()
}
