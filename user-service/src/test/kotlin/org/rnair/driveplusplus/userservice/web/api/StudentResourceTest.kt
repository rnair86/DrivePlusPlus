package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.hamcrest.CoreMatchers.equalTo
import org.hamcrest.CoreMatchers.hasItem
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.GetStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudent
import org.rnair.driveplusplus.userservice.application.usecase.SearchStudentsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfile
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfileUseCase
import org.rnair.driveplusplus.userservice.core.exceptions.EmailAlreadyRegisteredException
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UpdateStudentProfileAdapter
import org.rnair.driveplusplus.userservice.web.dtos.RegisterStudentRequest
import org.rnair.driveplusplus.userservice.web.dtos.StudentResponse
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStudentProfileRequest
import java.security.Principal
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class StudentResourceTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    @Inject
    lateinit var studentProfiles: StudentProfileRepository

    private val createdUserIds = mutableListOf<UUID>()
    private val createdEmails = mutableListOf<String>()

    @AfterEach
    fun cleanup() {
        fixtures.deleteUsers(createdUserIds, createdEmails)
        createdUserIds.clear()
        createdEmails.clear()
    }

    @Test
    fun registersStudentAndReturnsCreatedStatusWithResponse() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val request =
            RegisterStudentRequest(
                email = "student@example.com",
                password = "password",
                firstName = "Blake",
                lastName = "Harper",
                phone = "555-4001",
                dateOfBirth = LocalDate.now().minusYears(19),
                guardianContact = null,
            )
        val profile =
            StudentProfile(
                userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000004001")),
                firstName = "Blake",
                lastName = "Harper",
                phone = "555-4001",
                dateOfBirth = LocalDate.now().minusYears(19),
                guardianContact = null,
                licenseStage = LicenseStage.LEARNER,
            )

        every { registerUseCase.execute(any()) } returns view(profile)

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        val response = resource.register(request)

        assertEquals(201, response.status)
        verify(exactly = 1) { registerUseCase.execute(any()) }
    }

    @Test
    fun forwardsRegisterRequestFieldsToUseCase() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val request =
            RegisterStudentRequest(
                email = "student@example.com",
                password = "password",
                firstName = "Blake",
                lastName = "Harper",
                phone = "555-4001",
                dateOfBirth = LocalDate.now().minusYears(19),
                guardianContact = null,
            )
        val profile =
            StudentProfile(
                userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000004001")),
                firstName = "Blake",
                lastName = "Harper",
                phone = "555-4001",
                dateOfBirth = LocalDate.now().minusYears(19),
                guardianContact = null,
            )

        every { registerUseCase.execute(any()) } returns view(profile)

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        resource.register(request)

        verify(exactly = 1) {
            registerUseCase.execute(
                withArg {
                    assertEquals("student@example.com", it.email)
                    assertEquals("password", it.password)
                    assertEquals("Blake", it.firstName)
                    assertEquals("Harper", it.lastName)
                    assertEquals("555-4001", it.phone)
                    assertEquals(LocalDate.now().minusYears(19), it.dateOfBirth)
                    assertEquals(null, it.guardianContact)
                },
            )
        }
    }

    @Test
    fun propagatesDuplicateEmailExceptionWhenRegistering() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val request =
            RegisterStudentRequest(
                email = "duplicate@example.com",
                password = "password",
                firstName = "Alex",
                lastName = "Morgan",
                phone = null,
                dateOfBirth = null,
                guardianContact = null,
            )

        every { registerUseCase.execute(any()) } throws EmailAlreadyRegisteredException("duplicate@example.com")

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        assertThrows<EmailAlreadyRegisteredException> {
            resource.register(request)
        }

        verify(exactly = 1) { registerUseCase.execute(any()) }
    }

    @Test
    fun returnsStudentProfileWhenGettingById() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val userId = UUID.fromString("00000000-0000-0000-0000-000000004002")
        val profile =
            StudentProfile(
                userId = UserId(userId),
                firstName = "Casey",
                lastName = "Mitchell",
                phone = "555-4002",
                dateOfBirth = LocalDate.now().minusYears(18),
                guardianContact = "guardian@example.com",
                licenseStage = LicenseStage.LEARNER,
            )

        every { getUseCase.execute(UserId(userId)) } returns view(profile)

        val resource =
            StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("STUDENT"), userId.toString()))

        val response = resource.get(userId)

        assertEquals(userId, response.userId)
        assertEquals("Casey", response.firstName)
        assertEquals("Mitchell", response.lastName)
        assertEquals(LicenseStage.LEARNER, response.licenseStage)
        verify(exactly = 1) { getUseCase.execute(UserId(userId)) }
    }

    @Test
    fun throwsWhenGettingNonExistentStudent() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val userId = UUID.fromString("00000000-0000-0000-0000-000000004003")

        every { getUseCase.execute(UserId(userId)) } throws UserNotFoundException(UserId(userId))

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        assertThrows<UserNotFoundException> {
            resource.get(userId)
        }

        verify(exactly = 1) { getUseCase.execute(UserId(userId)) }
    }

    @Test
    fun searchesStudentsWithQueryAndPaginationParameters() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val profile =
            StudentProfile(
                userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000004005")),
                firstName = "Casey",
                lastName = "Reed",
                phone = "555-4005",
                dateOfBirth = LocalDate.now().minusYears(19),
                guardianContact = null,
                licenseStage = LicenseStage.PROVISIONAL,
            )
        val expectedResult =
            PageResult<StudentView>(
                items = listOf(view(profile)),
                page = 1,
                size = 10,
                totalElements = 1,
            )

        every { searchUseCase.execute("casey", PageRequest(1, 10)) } returns expectedResult

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        val result = resource.search("casey", 1, 10)

        assertEquals(1, result.page)
        assertEquals(10, result.size)
        assertEquals(1, result.totalElements)
        assertEquals(1, result.items.size)
        val item = result.items.single()
        assertEquals(profile.userId.value, item.userId)
        assertEquals(profile.firstName, item.firstName)
        assertEquals(profile.lastName, item.lastName)
        assertEquals(LicenseStage.PROVISIONAL, item.licenseStage)
        verify(exactly = 1) { searchUseCase.execute("casey", PageRequest(1, 10)) }
    }

    @Test
    fun searchesStudentsWithDefaultPageAndSizeWhenNotProvided() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val expectedResult =
            PageResult<StudentView>(
                items = emptyList(),
                page = 0,
                size = 20,
                totalElements = 0,
            )

        every { searchUseCase.execute(null, PageRequest(0, 20)) } returns expectedResult

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        val result = resource.search(null, null, null)

        assertEquals(PageResult(emptyList<StudentResponse>(), 0, 20, 0), result)
        verify(exactly = 1) { searchUseCase.execute(null, PageRequest(0, 20)) }
    }

    @Test
    fun updatesStudentAndReturnsUpdatedResponse() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val userId = UUID.fromString("00000000-0000-0000-0000-000000004004")
        val currentProfile =
            StudentProfile(
                userId = UserId(userId),
                firstName = "Dakota",
                lastName = "Lewis",
                phone = "555-4003",
                dateOfBirth = LocalDate.now().minusYears(20),
                guardianContact = null,
            )
        val updateRequest =
            UpdateStudentProfileRequest(
                firstName = "Dakota",
                lastName = "Stone",
                phone = "555-4004",
                guardianContact = "new@example.com",
            )
        val updatedProfile =
            StudentProfile(
                userId = UserId(userId),
                firstName = "Dakota",
                lastName = "Stone",
                phone = "555-4004",
                dateOfBirth = LocalDate.now().minusYears(20),
                guardianContact = "new@example.com",
            )

        every { getUseCase.executeForUpdate(UserId(userId)) } returns view(currentProfile)
        every { updateUseCase.execute(any()) } returns updatedProfile

        val resource =
            StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("STUDENT"), userId.toString()))

        val response = resource.update(userId, updateRequest)

        assertEquals(userId, response.userId)
        assertEquals("Dakota", response.firstName)
        assertEquals("Stone", response.lastName)
        assertEquals(LicenseStage.LEARNER, response.licenseStage)
        verify(exactly = 1) { getUseCase.executeForUpdate(UserId(userId)) }
        verify(exactly = 1) { updateUseCase.execute(any()) }
    }

    @Test
    fun throwsWhenUpdatingNonExistentStudent() {
        val registerUseCase = mockk<RegisterStudent>()
        val getUseCase = mockk<GetStudentUseCase>()
        val searchUseCase = mockk<SearchStudentsUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val userId = UUID.fromString("00000000-0000-0000-0000-000000004005")
        val updateRequest =
            UpdateStudentProfileRequest(
                firstName = "First",
                lastName = "Last",
                phone = null,
                guardianContact = null,
            )

        every { getUseCase.executeForUpdate(UserId(userId)) } throws UserNotFoundException(UserId(userId))

        val resource = StudentResource(registerUseCase, getUseCase, searchUseCase, updateUseCase, identityMock(setOf("ADMIN")))

        assertThrows<UserNotFoundException> {
            resource.update(userId, updateRequest)
        }

        verify(exactly = 1) { getUseCase.executeForUpdate(UserId(userId)) }
        verify(exactly = 0) { updateUseCase.execute(any()) }
    }

    @Test
    fun unitOwnershipChecksRejectNonOwnerAndWrongRoleBeforeUseCaseLookup() {
        val getUseCase = mockk<GetStudentUseCase>()
        val updateUseCase = mockk<UpdateStudentProfile>()
        val targetId = UUID.fromString("00000000-0000-0000-0000-000000004006")
        val otherId = UUID.fromString("00000000-0000-0000-0000-000000004007")
        val request = UpdateStudentProfileRequest("First", "Last", null, null)

        val otherStudentResource =
            StudentResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("STUDENT"), otherId.toString()))
        assertThrows<ForbiddenException> { otherStudentResource.get(targetId) }
        assertThrows<ForbiddenException> { otherStudentResource.update(targetId, request) }

        val instructorResource =
            StudentResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("INSTRUCTOR"), targetId.toString()))
        assertThrows<ForbiddenException> { instructorResource.get(targetId) }
        assertThrows<ForbiddenException> { instructorResource.update(targetId, request) }

        val nonUuidSubResource =
            StudentResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("STUDENT"), "not-a-uuid"))
        assertThrows<ForbiddenException> { nonUuidSubResource.get(targetId) }
        assertThrows<ForbiddenException> { nonUuidSubResource.update(targetId, request) }

        val nullSubResource = StudentResource(mockk(), getUseCase, mockk(), updateUseCase, identityMock(setOf("STUDENT"), null))
        assertThrows<ForbiddenException> { nullSubResource.get(targetId) }
        assertThrows<ForbiddenException> { nullSubResource.update(targetId, request) }

        val nonJwtPrincipalIdentity =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("STUDENT")
                every { principal } returns Principal { targetId.toString() }
            }
        val nonJwtResource = StudentResource(mockk(), getUseCase, mockk(), updateUseCase, nonJwtPrincipalIdentity)
        assertThrows<ForbiddenException> { nonJwtResource.get(targetId) }
        assertThrows<ForbiddenException> { nonJwtResource.update(targetId, request) }

        verify(exactly = 0) { getUseCase.execute(any()) }
        verify(exactly = 0) { getUseCase.executeForUpdate(any()) }
        verify(exactly = 0) { updateUseCase.execute(any()) }
    }

    @Test
    fun unauthenticatedRequestsReturn401AndLeaveDataUnchanged() {
        val (_, student) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val email = "unauth-student-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .contentType(ContentType.JSON)
            .body(registerStudentPayload(email))
            .`when`()
            .post("/api/v1/students")
            .then()
            .statusCode(401)
        assertFalse(fixtures.accountExistsByEmail(email))

        given()
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(401)

        given()
            .`when`()
            .get("/api/v1/students/${student.userId.value}")
            .then()
            .statusCode(401)

        given()
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Changed","lastName":"Name","phone":"000-0000","guardianContact":"x@example.com"}""")
            .`when`()
            .put("/api/v1/students/${student.userId.value}")
            .then()
            .statusCode(401)
        assertEquals(student, fixtures.findStudent(student.userId.value))
    }

    @Test
    fun adminSearchesStudentsWithNoQueryParametersUsingDefaultPageAndSize() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        given()
            .auth()
            .oauth2(adminToken)
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(200)
            .body("page", equalTo(0))
            .body("size", equalTo(20))
    }

    @Test
    fun registrationConflictsAndMissingGuardianCarryStableErrorTypes() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        val (existing, _) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val minorEmail = "minor-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body(
                """{"email":"${existing.email}","password":"password1","firstName":"Dup","lastName":"Licate",""" +
                    """"phone":null,"dateOfBirth":null,"guardianContact":null}""",
            ).`when`()
            .post("/api/v1/students")
            .then()
            .statusCode(409)
            .body("type", equalTo("urn:dpp:email-already-registered"))

        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body(
                """{"email":"$minorEmail","password":"password1","firstName":"Min","lastName":"Or",""" +
                    """"phone":null,"dateOfBirth":"${LocalDate.now().minusYears(16)}","guardianContact":null}""",
            ).`when`()
            .post("/api/v1/students")
            .then()
            .statusCode(422)
            .body("type", equalTo("urn:dpp:minor-missing-guardian"))
    }

    @Test
    fun getByIdReturnsAccountAndProfileFields() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val (account, _) =
            fixtures
                .createStudent(phone = "555-7000", dateOfBirth = LocalDate.of(2001, 2, 3), guardianContact = "g@example.com")
                .also { createdUserIds += it.first.id.value }
        fixtures.setStatus(account.id.value, AccountStatus.SUSPENDED)

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .`when`()
            .get("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("email", equalTo(account.email))
            .body("status", equalTo("SUSPENDED"))
            .body("phone", equalTo("555-7000"))
            .body("dateOfBirth", equalTo("2001-02-03"))
            .body("guardianContact", equalTo("g@example.com"))
    }

    @Test
    fun searchMatchesEmailAndNamesAndOrdersByLastFirstAndId() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        // letters only, so the tag cannot collide with other test data
        val tag = "zz" + UUID.randomUUID().toString().filter { it.isLetter() }

        fun student(
            first: String,
            last: String,
            guardian: String? = null,
        ) = fixtures
            .createStudent(firstName = first, lastName = last, guardianContact = guardian)
            .first
            .also { createdUserIds += it.id.value }

        val zed = student("Amy", "${tag}Zed")
        val shahPriya = student("Priya", "${tag}Shah", guardian = "guardian@example.com")
        // inserted in descending id order, so only the userId tie-break returns them ascending
        val twinIds = List(2) { UUID.randomUUID() }.sortedByDescending { it.toString() }
        twinIds.forEach { id ->
            fixtures.createStudent(firstName = "Anil", lastName = "${tag}Shah", id = id)
            createdUserIds += id
        }
        val twins = twinIds.reversed().map { it.toString() }

        fun search(q: String) =
            given()
                .auth()
                .oauth2(adminToken)
                .queryParam("q", q)
                .`when`()
                .get("/api/v1/students")
                .then()
                .statusCode(200)

        search(tag.uppercase())
            .body("totalElements", equalTo(4))
            .body("items.userId", equalTo(twins + shahPriya.id.value.toString() + zed.id.value.toString()))
        search("  priya ${tag}sh ")
            .body("totalElements", equalTo(1))
            .body("items[0].userId", equalTo(shahPriya.id.value.toString()))
            .body("items[0].email", equalTo(shahPriya.email))
            .body("items[0].status", equalTo("ACTIVE"))
            .body("items[0].phone", equalTo("555-1000"))
            .body("items[0].dateOfBirth", equalTo("2000-05-10"))
            .body("items[0].guardianContact", equalTo("guardian@example.com"))
        search(shahPriya.email.uppercase())
            .body("totalElements", equalTo(1))
            .body("items[0].userId", equalTo(shahPriya.id.value.toString()))
        search("$tag%").body("totalElements", equalTo(0))

        val staff = fixtures.createUser(UserRole.INSTRUCTOR).also { createdUserIds += it.id.value }
        fixtures.createStudentProfile(staff.id, firstName = "Staff", lastName = "${tag}Staff")
        search("${tag}staff")
            .body("totalElements", equalTo(0))
            .body("items.size()", equalTo(0))

        given()
            .auth()
            .oauth2(adminToken)
            .queryParam("q", tag)
            .queryParam("page", 1)
            .queryParam("size", 3)
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(200)
            .body("totalElements", equalTo(4))
            .body("items.userId", equalTo(listOf(zed.id.value.toString())))
    }

    @Test
    fun adminCanRegisterSearchGetAndUpdateAnyStudent() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        val uniqueTag = UUID.randomUUID().toString().take(8)
        val regEmail = "reg-student-$uniqueTag@example.com".also { createdEmails += it }
        val createdId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(adminToken)
                    .contentType(ContentType.JSON)
                    .body(registerStudentPayload(regEmail, firstName = "Search$uniqueTag", lastName = "Person"))
                    .`when`()
                    .post("/api/v1/students")
                    .then()
                    .statusCode(201)
                    .body("firstName", equalTo("Search$uniqueTag"))
                    .body("lastName", equalTo("Person"))
                    .body("licenseStage", equalTo("LEARNER"))
                    .extract()
                    .path<String>("userId"),
            )
        createdUserIds += createdId
        assertNotNull(fixtures.findStudent(createdId))

        given()
            .auth()
            .oauth2(adminToken)
            .queryParam("q", "Search$uniqueTag")
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(200)
            .body("items.firstName", hasItem("Search$uniqueTag"))
            .body("items[0].userId", equalTo(createdId.toString()))
            .body("items[0].licenseStage", equalTo("LEARNER"))
            .body("page", equalTo(0))
            .body("totalElements", equalTo(1))

        given()
            .auth()
            .oauth2(adminToken)
            .`when`()
            .get("/api/v1/students/$createdId")
            .then()
            .statusCode(200)
            .body("userId", equalTo(createdId.toString()))
            .body("firstName", equalTo("Search$uniqueTag"))

        val beforeAccount = fixtures.findAccount(createdId)!!
        val beforeProfile = fixtures.findStudent(createdId)!!

        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"UpdatedFirst","lastName":"UpdatedLast","phone":"555-9999","guardianContact":"guard@example.com"}""")
            .`when`()
            .put("/api/v1/students/$createdId")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("UpdatedFirst"))
            .body("lastName", equalTo("UpdatedLast"))
            .body("email", equalTo(regEmail))
            .body("status", equalTo("ACTIVE"))

        val afterProfile = fixtures.findStudent(createdId)!!
        val afterAccount = fixtures.findAccount(createdId)!!
        assertEquals("UpdatedFirst", afterProfile.firstName)
        assertEquals("UpdatedLast", afterProfile.lastName)
        assertEquals("555-9999", afterProfile.phone)
        assertEquals("guard@example.com", afterProfile.guardianContact)
        assertEquals(beforeProfile.dateOfBirth, afterProfile.dateOfBirth)
        assertEquals(beforeProfile.licenseStage, afterProfile.licenseStage)
        assertEquals(beforeAccount.email, afterAccount.email)
        assertEquals(beforeAccount.role, afterAccount.role)
        assertEquals(beforeAccount.status, afterAccount.status)
        assertEquals(beforeAccount.passwordHash, afterAccount.passwordHash)
    }

    @Test
    fun studentCanGetAndUpdateOwnEditableProfileWithoutChangingProtectedFields() {
        val (account, beforeProfile) =
            fixtures
                .createStudent(
                    firstName = "Self",
                    lastName = "Student",
                    phone = "555-1111",
                    dateOfBirth = LocalDate.of(1999, 8, 15),
                    guardianContact = "old-guardian@example.com",
                    licenseStage = LicenseStage.PROVISIONAL,
                ).also { createdUserIds += it.first.id.value }
        val token = TestJwtTokens.tokenFor(account.id.value, UserRole.STUDENT)

        given()
            .auth()
            .oauth2(token)
            .`when`()
            .get("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("userId", equalTo(account.id.value.toString()))
            .body("firstName", equalTo("Self"))
            .body("lastName", equalTo("Student"))
            .body("licenseStage", equalTo("PROVISIONAL"))

        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(
                """
                {
                  "firstName": "SelfUpdated",
                  "lastName": "StudentUpdated",
                  "phone": "555-2222",
                  "guardianContact": "new-guardian@example.com",
                  "email": "hijack@example.com",
                  "password": "hijack-password",
                  "role": "ADMIN",
                  "status": "SUSPENDED"
                }
                """.trimIndent(),
            ).`when`()
            .put("/api/v1/students/${account.id.value}")
            .then()
            .statusCode(200)
            .body("firstName", equalTo("SelfUpdated"))
            .body("lastName", equalTo("StudentUpdated"))
            .body("licenseStage", equalTo("PROVISIONAL"))

        val afterProfile = fixtures.findStudent(account.id.value)!!
        val afterAccount = fixtures.findAccount(account.id.value)!!
        assertEquals("SelfUpdated", afterProfile.firstName)
        assertEquals("StudentUpdated", afterProfile.lastName)
        assertEquals("555-2222", afterProfile.phone)
        assertEquals("new-guardian@example.com", afterProfile.guardianContact)
        assertEquals(beforeProfile.dateOfBirth, afterProfile.dateOfBirth)
        assertEquals(LicenseStage.PROVISIONAL, afterProfile.licenseStage)
        assertEquals(account.email, afterAccount.email)
        assertEquals(UserRole.STUDENT, afterAccount.role)
        assertEquals(AccountStatus.ACTIVE, afterAccount.status)
        assertEquals(account.passwordHash, afterAccount.passwordHash)
    }

    @Test
    fun studentReceives403ForDirectoryRegistrationOtherUsersAndBadSubjects() {
        val (caller, callerProfile) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val (_, other) = fixtures.createStudent(firstName = "Other", lastName = "Student").also { createdUserIds += it.first.id.value }
        val callerToken = TestJwtTokens.tokenFor(caller.id.value, UserRole.STUDENT)
        val blockedEmail = "blocked-student-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(callerToken)
            .contentType(ContentType.JSON)
            .body(registerStudentPayload(blockedEmail))
            .`when`()
            .post("/api/v1/students")
            .then()
            .statusCode(403)
        assertFalse(fixtures.accountExistsByEmail(blockedEmail))

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/students/${other.userId.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .`when`()
            .get("/api/v1/students/${UUID.randomUUID()}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(callerToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${other.userId.value}")
            .then()
            .statusCode(403)
        assertEquals(other, fixtures.findStudent(other.userId.value))

        val nonUuidToken = TestJwtTokens.tokenWithRawSubject("not-a-uuid", setOf("STUDENT"))
        given()
            .auth()
            .oauth2(nonUuidToken)
            .`when`()
            .get("/api/v1/students/${caller.id.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(nonUuidToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${caller.id.value}")
            .then()
            .statusCode(403)
        assertEquals(callerProfile, fixtures.findStudent(caller.id.value))

        val missingSubToken = TestJwtTokens.tokenWithRawSubject(null, setOf("STUDENT"))
        given()
            .auth()
            .oauth2(missingSubToken)
            .`when`()
            .get("/api/v1/students/${caller.id.value}")
            .then()
            .statusCode(401)
    }

    @Test
    fun instructorReceives403ForAllStudentRoutesAndLeavesDataUnchanged() {
        val (instructor, instructorProfile) = fixtures.createInstructor().also { createdUserIds += it.first.id.value }
        val (_, student) = fixtures.createStudent().also { createdUserIds += it.first.id.value }
        val instructorToken = TestJwtTokens.tokenFor(instructor.id.value, UserRole.INSTRUCTOR)
        val blockedEmail = "instructor-blocked-${UUID.randomUUID()}@example.com".also { createdEmails += it }

        given()
            .auth()
            .oauth2(instructorToken)
            .contentType(ContentType.JSON)
            .body(registerStudentPayload(blockedEmail))
            .`when`()
            .post("/api/v1/students")
            .then()
            .statusCode(403)
        assertFalse(fixtures.accountExistsByEmail(blockedEmail))

        given()
            .auth()
            .oauth2(instructorToken)
            .`when`()
            .get("/api/v1/students")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(instructorToken)
            .`when`()
            .get("/api/v1/students/${student.userId.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(instructorToken)
            .`when`()
            .get("/api/v1/students/${instructor.id.value}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(instructorToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${student.userId.value}")
            .then()
            .statusCode(403)
        assertEquals(student, fixtures.findStudent(student.userId.value))
        assertTrue(fixtures.findAccount(student.userId.value) != null)

        given()
            .auth()
            .oauth2(instructorToken)
            .contentType(ContentType.JSON)
            .body("""{"firstName":"Tampered","lastName":"Name","phone":"000","guardianContact":null}""")
            .`when`()
            .put("/api/v1/students/${instructor.id.value}")
            .then()
            .statusCode(403)
        assertNull(fixtures.findStudent(instructor.id.value))
        assertEquals(instructorProfile, fixtures.findInstructor(instructor.id.value))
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

        studentSaveOverlappedByAdmin(
            account.id.value,
            studentBody = """{"firstName":"Alex","lastName":"Rivera","phone":"555-4321"}""",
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

        studentSaveOverlappedByAdmin(
            account.id.value,
            studentBody = """{"firstName":"Alex","lastName":"Rivera","guardianContact":null}""",
            adminBody =
                """{"firstName":"Alex","lastName":"Rivera","guardianContact":"parent@example.com",""" +
                    """"dateOfBirth":"$minorBirthDate"}""",
        )

        val stored = fixtures.findStudent(account.id.value)!!
        assertEquals(minorBirthDate, stored.dateOfBirth)
        assertEquals("parent@example.com", stored.guardianContact)
    }

    /** Sends the admin's update after the student's request has read the profile and before it saves. */
    private fun studentSaveOverlappedByAdmin(
        studentId: UUID,
        studentBody: String,
        adminBody: String,
    ) {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }

        // Signed here: the background thread has no access to the signing key.
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        val studentToken = TestJwtTokens.tokenFor(studentId, UserRole.STUDENT)

        fun put(
            token: String,
            body: String,
        ) = given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(body)
            .`when`()
            .put("/api/v1/students/$studentId")
            .statusCode()

        val started = AtomicBoolean()
        lateinit var adminRequest: CompletableFuture<Int>
        val saveAfterTheAdminRequest =
            mockk<UpdateStudentProfileAdapter> {
                every { execute(any()) } answers {
                    if (started.compareAndSet(false, true)) {
                        adminRequest = CompletableFuture.supplyAsync { put(adminToken, adminBody) }
                        // Long enough for the admin request to finish if nothing makes it wait.
                        runCatching { adminRequest.get(2, TimeUnit.SECONDS) }
                    }
                    QuarkusTransaction.joiningExisting().call { UpdateStudentProfileUseCase(studentProfiles).execute(firstArg()) }
                }
            }
        QuarkusMock.installMockForType(saveAfterTheAdminRequest, UpdateStudentProfile::class.java)

        assertEquals(200, put(studentToken, studentBody))
        assertEquals(200, adminRequest.get(10, TimeUnit.SECONDS))
    }

    private fun view(profile: StudentProfile) = StudentView(profile, "student@example.com", AccountStatus.ACTIVE)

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

    private fun registerStudentPayload(
        email: String,
        firstName: String = "Test",
        lastName: String = "Student",
    ): String =
        """
        {
          "email": "$email",
          "password": "password123",
          "firstName": "$firstName",
          "lastName": "$lastName",
          "phone": "555-3000",
          "dateOfBirth": "2000-01-15",
          "guardianContact": null
        }
        """.trimIndent()
}
