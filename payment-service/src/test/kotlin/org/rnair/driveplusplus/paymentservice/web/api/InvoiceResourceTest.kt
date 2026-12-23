package org.rnair.driveplusplus.paymentservice.web.api

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.path.json.JsonPath
import io.restassured.path.json.config.JsonPathConfig
import io.restassured.path.json.config.JsonPathConfig.NumberReturnType
import io.smallrye.jwt.build.Jwt
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.ListInvoicesForStudentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPayment
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceAlreadyPaidException
import org.rnair.driveplusplus.paymentservice.core.exceptions.OverpaymentException
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceBalance
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.models.PaymentId
import org.rnair.driveplusplus.paymentservice.web.dtos.CreateInvoiceRequest
import org.rnair.driveplusplus.paymentservice.web.dtos.RecordPaymentRequest
import java.math.BigDecimal
import java.security.Principal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class InvoiceResourceTest {
    @Test
    fun createsInvoiceAndReturnsCreatedStatus() {
        val create = mockk<CreateInvoice>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b201")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-00000000b202")
        val dueDate = LocalDate.of(2026, 11, 5)
        every { create.execute(any(), any(), any(), any()) } returns invoice(studentId, enrollmentId, dueDate)

        val response =
            resource(create = create).create(CreateInvoiceRequest(studentId, enrollmentId, BigDecimal("150.00"), dueDate))

        assertEquals(201, response.status)
        verify(exactly = 1) { create.execute(studentId, enrollmentId, BigDecimal("150.00"), dueDate) }
    }

    @Test
    fun listsInvoicesForStudent() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.randomUUID()
        every { list.execute(studentId) } returns listOf(InvoiceBalance(invoice(studentId, null, LocalDate.of(2026, 11, 5))))

        val result = resource(list = list).list(studentId)

        assertEquals(studentId, result.single().studentId)
        assertEquals("PENDING", result.single().status)
    }

    @Test
    fun cancelsInvoiceAndReturnsNoContent() {
        val cancel = mockk<CancelInvoice>()
        val id = UUID.randomUUID()
        every { cancel.execute(InvoiceId(id)) } just runs

        val response = resource(cancel = cancel).cancel(id)

        assertEquals(204, response.status)
    }

    @Test
    fun recordsPaymentAndReturnsCreatedStatus() {
        val record = mockk<RecordPayment>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000b210")
        every { record.execute(any(), any(), any(), any()) } returns
            Payment(PaymentId(UUID.randomUUID()), InvoiceId(id), BigDecimal("25.00"), Instant.parse("2026-10-22T12:00:00Z"), "CARD")

        val response = resource(record = record).recordPayment(id, RecordPaymentRequest(BigDecimal("25.00"), "CARD"), null)

        assertEquals(201, response.status)
        verify(exactly = 1) { record.execute(InvoiceId(id), BigDecimal("25.00"), "CARD", null) }
    }

    @Test
    fun studentListsOnlyTheirOwnInvoices() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b220")
        every { list.execute(studentId) } returns listOf(InvoiceBalance(invoice(studentId, null, LocalDate.of(2026, 11, 5))))

        val result = resource(list = list, identity = identity(setOf("STUDENT"), studentId.toString())).list(studentId)

        assertEquals(studentId, result.single().studentId)
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun administratorListsInvoicesForAnyStudent() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b221")
        every { list.execute(studentId) } returns emptyList()

        val result =
            resource(list = list, identity = identity(setOf("ADMIN"), UUID.randomUUID().toString())).list(studentId)

        assertEquals(0, result.size)
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun rejectedReadersNeverReachTheListUseCase() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b222")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000b223")
        val uppercase = identity(setOf("STUDENT"), studentId.toString().uppercase())
        val shortSegment = identity(setOf("STUDENT"), studentId.toString().removePrefix("0"))
        val nonJwt =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("STUDENT")
                every { principal } returns Principal { studentId.toString() }
            }
        val callers =
            listOf(
                identity(setOf("STUDENT"), otherId.toString()),
                identity(setOf("INSTRUCTOR"), studentId.toString()),
                identity(setOf("INSTRUCTOR", "STUDENT"), studentId.toString()),
                identity(emptySet(), studentId.toString()),
                identity(setOf("STUDENT"), null),
                identity(setOf("STUDENT"), "not-a-uuid"),
                uppercase,
                shortSegment,
                nonJwt,
            )

        callers.forEach { who ->
            val list = mockk<ListInvoicesForStudentUseCase>()
            every { list.execute(any()) } returns emptyList()
            assertThrows<ForbiddenException> { resource(list = list, identity = who).list(studentId) }
            verify(exactly = 0) { list.execute(any()) }
        }
    }

    @Test
    fun onlyAnAdministratorCanCreateCancelOrRecordPayment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b224")
        val invoiceId = UUID.fromString("00000000-0000-0000-0000-00000000b225")
        val dueDate = LocalDate.of(2026, 11, 5)
        val createRequest = CreateInvoiceRequest(studentId, null, BigDecimal("150.00"), dueDate)
        val paymentRequest = RecordPaymentRequest(BigDecimal("25.00"), "CARD")
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val create = mockk<CreateInvoice>()
            val cancel = mockk<CancelInvoice>()
            val record = mockk<RecordPayment>()
            every { create.execute(any(), any(), any(), any()) } returns invoice(studentId, null, dueDate)
            every { cancel.execute(any()) } just runs
            every { record.execute(any(), any(), any(), any()) } returns
                Payment(
                    PaymentId(UUID.randomUUID()),
                    InvoiceId(invoiceId),
                    BigDecimal("25.00"),
                    Instant.parse("2026-10-22T12:00:00Z"),
                    "CARD",
                )
            val api = resource(create = create, cancel = cancel, record = record, identity = identity(roles, studentId.toString()))

            assertThrows<ForbiddenException> { api.create(createRequest) }
            assertThrows<ForbiddenException> { api.cancel(invoiceId) }
            assertThrows<ForbiddenException> { api.recordPayment(invoiceId, paymentRequest, null) }
            verify(exactly = 0) { create.execute(any(), any(), any(), any()) }
            verify(exactly = 0) { cancel.execute(any()) }
            verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
        }
    }

    @Test
    fun propagatesPaidAndOverpaymentConflicts() {
        val record = mockk<RecordPayment>()
        val cancel = mockk<CancelInvoice>()
        val id = UUID.randomUUID()
        every { record.execute(any(), any(), any(), any()) } throws OverpaymentException(InvoiceId(id))
        every { cancel.execute(any()) } throws InvoiceAlreadyPaidException(InvoiceId(id))

        val resource = resource(cancel = cancel, record = record)
        assertThrows<OverpaymentException> { resource.recordPayment(id, RecordPaymentRequest(BigDecimal.TEN, "CASH"), null) }
        assertThrows<InvoiceAlreadyPaidException> { resource.cancel(id) }
    }

    @Test
    fun invalidAmountsNeverReachTheUseCases() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b230")
        val dueDate = LocalDate.of(2026, 12, 20)
        listOf("0.00", "-1.00", "10.001", "100000000.00").forEach { raw ->
            val create = mockk<CreateInvoice>()
            val record = mockk<RecordPayment>()
            val api = resource(create = create, record = record)
            assertThrows<InvalidMonetaryAmountException> {
                api.create(CreateInvoiceRequest(studentId, null, BigDecimal(raw), dueDate))
            }
            assertThrows<InvalidMonetaryAmountException> {
                api.recordPayment(UUID.randomUUID(), RecordPaymentRequest(BigDecimal(raw), "CASH"), null)
            }
            verify(exactly = 0) { create.execute(any(), any(), any(), any()) }
            verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
        }
    }

    private fun resource(
        create: CreateInvoice = mockk(),
        list: ListInvoicesForStudentUseCase = mockk(),
        cancel: CancelInvoice = mockk(),
        record: RecordPayment = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = InvoiceResource(create, list, cancel, record, identity)

    private fun identity(
        roles: Set<String>,
        subject: String?,
    ): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk {
            every { this@mockk.roles } returns roles
            every { principal } returns principalJwt
        }
    }

    private fun invoice(
        studentId: UUID,
        enrollmentId: UUID?,
        dueDate: LocalDate,
    ) = Invoice(
        id = InvoiceId(UUID.fromString("00000000-0000-0000-0000-00000000b210")),
        studentId = studentId,
        enrollmentId = enrollmentId,
        amount = BigDecimal("150.00"),
        dueDate = dueDate,
    )
}

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
class InvoiceResourceHttpTest {
    @Inject
    lateinit var entityManager: EntityManager

    private val invoiceIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        if (invoiceIds.isEmpty()) return
        QuarkusTransaction.requiringNew().run {
            invoiceIds.forEach { id ->
                entityManager
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'invoiceId' = CAST(?1 AS text)")
                    .setParameter(1, id)
                    .executeUpdate()
                entityManager.createNativeQuery("DELETE FROM payments WHERE invoice_id = ?1").setParameter(1, id).executeUpdate()
                // The database refuses to delete an enrollment invoice that has no audit link.
                entityManager
                    .createNativeQuery(
                        "INSERT INTO enrollment_invoice_link (invoice_id, enrollment_id, recorded_at) " +
                            "SELECT id, enrollment_id, now() FROM invoices WHERE id = ?1 AND enrollment_id IS NOT NULL " +
                            "ON CONFLICT DO NOTHING",
                    ).setParameter(1, id)
                    .executeUpdate()
                entityManager.createNativeQuery("DELETE FROM invoices WHERE id = ?1").setParameter(1, id).executeUpdate()
                entityManager
                    .createNativeQuery("DELETE FROM enrollment_invoice_link WHERE invoice_id = ?1")
                    .setParameter(1, id)
                    .executeUpdate()
            }
        }
        invoiceIds.clear()
    }

    @Test
    fun anonymousCallsReturn401() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c301")
        val invoiceId = createAsAdmin(studentId)
        given()
            .`when`()
            .get("/api/v1/invoices?studentId=$studentId")
            .then()
            .statusCode(401)
        given()
            .contentType(ContentType.JSON)
            .body(invoiceBody(studentId))
            .`when`()
            .post("/api/v1/invoices")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .delete("/api/v1/invoices/$invoiceId")
            .then()
            .statusCode(401)
        given()
            .contentType(ContentType.JSON)
            .body("""{"amount":10.00,"method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(401)
        assertEquals(1, countInvoices(studentId))
        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(0, countPayments(invoiceId))
    }

    @Test
    fun invalidTokensReturn401AndLeaveBillingUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c302")
        val invoiceId = createAsAdmin(studentId)
        val bearers =
            listOf(
                "not.a.jwt",
                Jwt
                    .issuer("user-service")
                    .groups(setOf("STUDENT"))
                    .expiresIn(Duration.ofMinutes(5))
                    .sign(),
                tamper(token(studentId.toString(), "ADMIN")),
            )
        bearers.forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/invoices?studentId=$studentId")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(invoiceBody(studentId))
                .`when`()
                .post("/api/v1/invoices")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .delete("/api/v1/invoices/$invoiceId")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"amount":10.00,"method":"CASH"}""")
                .`when`()
                .post("/api/v1/invoices/$invoiceId/payments")
                .then()
                .statusCode(401)
        }
        assertEquals(1, countInvoices(studentId))
        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(0, countPayments(invoiceId))
    }

    @Test
    fun forbiddenCallsReturn403AndLeaveBillingUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c311")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000c312")
        val student = token(studentId.toString(), "STUDENT")
        val instructor = token(studentId.toString(), "INSTRUCTOR")

        given()
            .auth()
            .oauth2(
                student,
            ).contentType(ContentType.JSON)
            .body(invoiceBody(studentId))
            .`when`()
            .post("/api/v1/invoices")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .contentType(ContentType.JSON)
            .body(invoiceBody(studentId))
            .`when`()
            .post("/api/v1/invoices")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .get("/api/v1/invoices?studentId=$studentId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .get("/api/v1/invoices?studentId=$otherId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(
                token(studentId.toString().uppercase(), "STUDENT"),
            ).`when`()
            .get("/api/v1/invoices?studentId=$studentId")
            .then()
            .statusCode(403)
        assertEquals(0, countInvoices(studentId))

        val invoiceId = createAsAdmin(studentId)
        val paymentsBefore = countPayments(invoiceId)

        given()
            .auth()
            .oauth2(student)
            .`when`()
            .delete("/api/v1/invoices/$invoiceId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"amount":10.00,"method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .contentType(ContentType.JSON)
            .body("""{"amount":10.00,"method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .delete("/api/v1/invoices/$invoiceId")
            .then()
            .statusCode(403)

        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(paymentsBefore, countPayments(invoiceId))
    }

    @Test
    fun administratorCanListCreateCancelAndRecordPayment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c321")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val invoiceId = createAsAdmin(studentId)

        given()
            .auth()
            .oauth2(
                token(studentId.toString(), "STUDENT"),
            ).`when`()
            .get("/api/v1/invoices?studentId=$studentId")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/invoices?studentId=$studentId")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"amount":10.00,"method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(201)
        assertEquals(1, countPayments(invoiceId))

        val unpaidId = createAsAdmin(studentId)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/invoices/$unpaidId")
            .then()
            .statusCode(204)
        assertEquals("CANCELLED", invoiceStatus(unpaidId))
    }

    @Test
    fun cancellingAPartiallyPaidInvoiceReturns409AndKeepsItsPayments() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c341")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val invoiceId = createAsAdmin(studentId)
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"amount":10.00,"method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(201)

        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/invoices/$invoiceId")
            .then()
            .statusCode(409)
        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(1, countPayments(invoiceId))
        assertEquals(0, BigDecimal("10.00").compareTo(storedAmount("SELECT amount FROM payments WHERE invoice_id = ?1", invoiceId)))
    }

    @Test
    fun cancellingAMissingInvoiceReturns404() {
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .`when`()
            .delete("/api/v1/invoices/${UUID.randomUUID()}")
            .then()
            .statusCode(404)
    }

    @Test
    fun rejectsInvalidInvoiceAndPaymentAmountsWithoutChangingStoredState() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c331")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        listOf("0.00", "-1.00", "10.001", "100000000.00").forEach { amount ->
            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body("""{"studentId":"$studentId","enrollmentId":null,"amount":$amount,"dueDate":"2026-12-20"}""")
                .`when`()
                .post("/api/v1/invoices")
                .then()
                .statusCode(422)
        }
        assertEquals(0, countInvoices(studentId))

        val invoiceId = createAsAdmin(studentId)
        listOf("0", "-1.00", "1.001", "100000000.00").forEach { amount ->
            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body("""{"amount":$amount,"method":"CASH"}""")
                .`when`()
                .post("/api/v1/invoices/$invoiceId/payments")
                .then()
                .statusCode(422)
        }
        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(0, countPayments(invoiceId))
    }

    @Test
    fun acceptsExactCentAmountsAndCompletesTheBalance() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c332")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val invoiceId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(admin)
                    .contentType(ContentType.JSON)
                    .body("""{"studentId":"$studentId","enrollmentId":null,"amount":"150.100","dueDate":"2026-12-20"}""")
                    .`when`()
                    .post("/api/v1/invoices")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        invoiceIds += invoiceId
        assertEquals(0, BigDecimal("150.10").compareTo(storedAmount("SELECT amount FROM invoices WHERE id = ?1", invoiceId)))

        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"amount":"10.100","method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(201)
        assertEquals("PENDING", invoiceStatus(invoiceId))
        assertEquals(0, BigDecimal("10.10").compareTo(storedAmount("SELECT amount FROM payments WHERE invoice_id = ?1", invoiceId)))

        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"amount":"200.00","method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(422)
        assertEquals(1, countPayments(invoiceId))
        assertEquals("PENDING", invoiceStatus(invoiceId))

        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"amount":"140.00","method":"CASH"}""")
            .`when`()
            .post("/api/v1/invoices/$invoiceId/payments")
            .then()
            .statusCode(201)
        assertEquals("PAID", invoiceStatus(invoiceId))
        assertEquals(2, countPayments(invoiceId))
    }

    @Test
    fun billingErrorsCarryDppErrorTypes() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c351")
        val invoiceId = createAsAdmin(studentId)

        pay(invoiceId, "150.01").statusCode(422).body("type", equalTo("urn:dpp:overpayment"))
        pay(invoiceId, "10.001").statusCode(422).body("type", equalTo("urn:dpp:invalid-monetary-amount"))
        pay(UUID.randomUUID(), "10.00").statusCode(404).body("type", equalTo("urn:dpp:invoice-not-found"))

        pay(invoiceId, "10.00").statusCode(201)
        cancel(invoiceId).statusCode(409).body("type", equalTo("urn:dpp:invoice-has-payments"))
        pay(invoiceId, "140.00").statusCode(201)
        pay(invoiceId, "1.00").statusCode(409).body("type", equalTo("urn:dpp:invoice-already-paid"))

        val cancelledId = createAsAdmin(studentId)
        cancel(cancelledId).statusCode(204)
        pay(cancelledId, "1.00").statusCode(409).body("type", equalTo("urn:dpp:invoice-cancelled"))

        val enrolled =
            """{"studentId":"$studentId","enrollmentId":"${UUID.randomUUID()}","amount":150.00,"dueDate":"2026-12-20"}"""
        invoiceIds += UUID.fromString(postInvoice(enrolled).statusCode(201).extract().path<String>("id"))
        postInvoice(enrolled).statusCode(409).body("type", equalTo("urn:dpp:duplicate-enrollment-invoice"))
    }

    @Test
    fun listReportsAmountPaidAndBalancePerInvoice() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c361")
        val partlyPaid = createAsAdmin(studentId)
        val unpaid = createAsAdmin(studentId)
        pay(partlyPaid, "60.45").statusCode(201)
        pay(partlyPaid, "39.82").statusCode(201)

        val body =
            admin()
                .`when`()
                .get("/api/v1/invoices?studentId=$studentId")
                .then()
                .statusCode(200)
                .extract()
                .asString()
        val money = JsonPath.from(body).using(JsonPathConfig(NumberReturnType.BIG_DECIMAL))
        val rows = money.getList<Map<String, Any>>("").associateBy { it["id"] }

        fun field(
            id: UUID,
            name: String,
        ) = rows.getValue(id.toString())[name].toString()
        assertEquals("100.27", field(partlyPaid, "amountPaid"))
        assertEquals("49.73", field(partlyPaid, "balance"))
        assertEquals("0.00", field(unpaid, "amountPaid"))
        assertEquals("150.00", field(unpaid, "balance"))

        postInvoice(invoiceBody(studentId))
            .statusCode(201)
            .body("amountPaid", equalTo(0.0f))
            .body("balance", equalTo(150.0f))
            .extract()
            .path<String>("id")
            .let { invoiceIds += UUID.fromString(it) }
    }

    @Test
    fun replayingAKeyReturnsTheFirstPaymentAndRecordsItOnce() {
        val invoiceId = createAsAdmin(UUID.fromString("00000000-0000-0000-0000-00000000c371"))
        val key = UUID.randomUUID().toString()

        // 150.00 settles the invoice, so the replay must win over the already-paid check.
        val first = pay(invoiceId, "150.00", key = key).statusCode(201).extract().asString()
        val replay = pay(invoiceId, "150.0", key = key).statusCode(201).extract().asString()

        assertEquals(JsonPath(first).getMap<String, Any>(""), JsonPath(replay).getMap<String, Any>(""))
        assertEquals(1, countPayments(invoiceId))
        assertEquals(1, countReceivedEvents(invoiceId))
        assertEquals("PAID", invoiceStatus(invoiceId))
    }

    @Test
    fun identicalPaymentsUnderDifferentKeysAreBothRecorded() {
        val invoiceId = createAsAdmin(UUID.fromString("00000000-0000-0000-0000-00000000c377"))

        pay(invoiceId, "10.00", key = UUID.randomUUID().toString()).statusCode(201)
        pay(invoiceId, "10.00", key = UUID.randomUUID().toString()).statusCode(201)

        assertEquals(2, countPayments(invoiceId))
        assertEquals(2, countReceivedEvents(invoiceId))
    }

    @Test
    fun reusingAKeyForADifferentPaymentReturns409() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c372")
        val invoiceId = createAsAdmin(studentId)
        val otherId = createAsAdmin(studentId)
        val key = UUID.randomUUID().toString()
        pay(invoiceId, "100.00", key = key).statusCode(201)

        listOf(
            pay(invoiceId, "50.00", key = key),
            pay(invoiceId, "120.00", key = key),
            pay(invoiceId, "100.00", "CARD", key),
            pay(otherId, "100.00", key = key),
        ).forEach { it.statusCode(409).body("type", equalTo("urn:dpp:idempotency-conflict")) }

        assertEquals(1, countPayments(invoiceId))
        assertEquals(0, countPayments(otherId))
    }

    @Test
    fun paymentsWithoutAKeyAreNeverDeduplicated() {
        val invoiceId = createAsAdmin(UUID.fromString("00000000-0000-0000-0000-00000000c373"))

        pay(invoiceId, "10.00").statusCode(201)
        pay(invoiceId, "10.00").statusCode(201)

        assertEquals(2, countPayments(invoiceId))
    }

    @Test
    fun aKeyThatIsNotAUuidIsRejected() {
        val invoiceId = createAsAdmin(UUID.fromString("00000000-0000-0000-0000-00000000c374"))

        pay(invoiceId, "10.00", key = "retry-1").statusCode(400)

        assertEquals(0, countPayments(invoiceId))
    }

    @Test
    fun concurrentRetriesOfOneKeyRecordOnePayment() {
        val invoiceId = createAsAdmin(UUID.fromString("00000000-0000-0000-0000-00000000c375"))
        val key = UUID.randomUUID().toString()

        val statuses = concurrently(List(8) { invoiceId }) { pay(it, "10.00", key = key).extract().statusCode() }

        assertEquals(List(8) { 201 }, statuses)
        assertEquals(1, countPayments(invoiceId))
    }

    @Test
    fun oneKeyRacedAcrossInvoicesRecordsOnePayment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c376")
        val ids = List(8) { createAsAdmin(studentId) }
        val key = UUID.randomUUID().toString()

        val statuses = concurrently(ids) { pay(it, "10.00", key = key).extract().statusCode() }

        assertEquals(listOf(201) + List(7) { 409 }, statuses.sorted())
        assertEquals(1L, ids.sumOf(::countPayments))
    }

    @Test
    fun listReturnsOnlyTheRequestedStudentsInvoices() {
        val first = UUID.fromString("00000000-0000-0000-0000-00000000c362")
        val second = UUID.fromString("00000000-0000-0000-0000-00000000c363")
        val firstInvoice = createAsAdmin(first)
        val secondInvoice = createAsAdmin(second)

        listOf(first to firstInvoice, second to secondInvoice).forEach { (student, invoice) ->
            val ids =
                admin()
                    .`when`()
                    .get("/api/v1/invoices?studentId=$student")
                    .then()
                    .statusCode(200)
                    .extract()
                    .path<List<String>>("id")
            assertEquals(listOf(invoice.toString()), ids)
        }
    }

    private fun <T> concurrently(
        ids: List<UUID>,
        call: (UUID) -> T,
    ): List<T> =
        Executors.newFixedThreadPool(ids.size).use { pool ->
            val start = CountDownLatch(1)
            val results =
                ids.map { id ->
                    pool.submit(
                        Callable {
                            start.await()
                            call(id)
                        },
                    )
                }
            start.countDown()
            results.map { it.get() }
        }

    private fun countReceivedEvents(invoiceId: UUID): Long =
        count(
            "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'payment.received' AND payload->>'invoiceId' = CAST(?1 AS text)",
            invoiceId,
        )

    private fun admin() = given().auth().oauth2(token(UUID.randomUUID().toString(), "ADMIN"))

    private fun postInvoice(body: String) =
        admin()
            .contentType(ContentType.JSON)
            .body(body)
            .`when`()
            .post("/api/v1/invoices")
            .then()

    private fun cancel(invoiceId: UUID) = admin().`when`().delete("/api/v1/invoices/$invoiceId").then()

    private fun pay(
        invoiceId: UUID,
        amount: String,
        method: String = "CASH",
        key: String? = null,
    ) = admin()
        .contentType(ContentType.JSON)
        .body("""{"amount":"$amount","method":"$method"}""")
        .apply { if (key != null) header("Idempotency-Key", key) }
        .`when`()
        .post("/api/v1/invoices/$invoiceId/payments")
        .then()

    private fun createAsAdmin(studentId: UUID): UUID {
        val id =
            given()
                .auth()
                .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                .contentType(ContentType.JSON)
                .body(invoiceBody(studentId))
                .`when`()
                .post("/api/v1/invoices")
                .then()
                .statusCode(201)
                .extract()
                .path<String>("id")
        val invoiceId = UUID.fromString(id)
        invoiceIds += invoiceId
        return invoiceId
    }

    private fun invoiceBody(studentId: UUID) = """{"studentId":"$studentId","enrollmentId":null,"amount":150.00,"dueDate":"2026-12-20"}"""

    private fun tamper(jwt: String): String {
        val signatureStart = jwt.lastIndexOf('.') + 1
        val flipped = if (jwt[signatureStart] == 'A') 'B' else 'A'
        return jwt.replaceRange(signatureStart, signatureStart + 1, flipped.toString())
    }

    private fun token(
        subject: String,
        role: String,
    ) = Jwt
        .issuer("user-service")
        .subject(subject)
        .groups(setOf(role))
        .expiresIn(Duration.ofMinutes(5))
        .sign()

    private fun countInvoices(studentId: UUID): Long = count("SELECT COUNT(*) FROM invoices WHERE student_id = ?1", studentId)

    private fun countPayments(invoiceId: UUID): Long = count("SELECT COUNT(*) FROM payments WHERE invoice_id = ?1", invoiceId)

    private fun storedAmount(
        sql: String,
        id: UUID,
    ): BigDecimal =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery(sql)
                .setParameter(1, id)
                .singleResult as BigDecimal
        }

    private fun invoiceStatus(invoiceId: UUID): String =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT status FROM invoices WHERE id = ?1")
                .setParameter(1, invoiceId)
                .singleResult
                .toString()
        }

    private fun count(
        sql: String,
        id: UUID,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            (
                entityManager
                    .createNativeQuery(sql)
                    .setParameter(1, id)
                    .singleResult as Number
            ).toLong()
        }
}
