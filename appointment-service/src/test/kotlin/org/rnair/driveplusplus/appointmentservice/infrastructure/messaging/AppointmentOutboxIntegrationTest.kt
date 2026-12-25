package org.rnair.driveplusplus.appointmentservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import io.quarkus.arc.Arc
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.appointmentservice.application.usecase.BookAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.DefineAvailability
import org.rnair.driveplusplus.appointmentservice.application.usecase.FindDueReminderAppointments
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = AppointmentOutboxInfrastructure::class, restrictToAnnotatedClass = true)
class AppointmentOutboxIntegrationTest {
    @Inject lateinit var entityManager: EntityManager

    @Inject lateinit var availability: DefineAvailability

    @Inject lateinit var book: BookAppointment

    @Inject lateinit var reminders: FindDueReminderAppointments

    @Inject lateinit var reschedule: RescheduleAppointment

    @Inject lateinit var cancel: CancelAppointment

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var eligibility: OutboxEligibility

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun aCommittedBookingStoresTheEventAndARolledBackBookingStoresNone() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c201")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c202")
        val otherStudentId = UUID.fromString("00000000-0000-0000-0000-00000000c203")
        openMonday(instructorId)

        val appointmentId =
            committed {
                book
                    .execute(
                        studentId,
                        instructorId,
                        Instant.parse("2026-12-14T15:00:00Z"),
                        Instant.parse("2026-12-14T16:00:00Z"),
                        "School gate",
                    ).id.value
            }

        assertEquals(listOf("appointment.created"), types(appointmentId))
        assertNull(publishedAt(appointmentId, "appointment.created"))

        forcedRollback {
            book.execute(
                otherStudentId,
                instructorId,
                Instant.parse("2026-12-14T17:00:00Z"),
                Instant.parse("2026-12-14T18:00:00Z"),
                "School gate",
            )
        }
        assertEquals(0L, count("SELECT count(*) FROM appointments WHERE student_id = ?1", otherStudentId))
        assertEquals(0L, count("SELECT count(*) FROM outbox_events WHERE payload->>'studentId' = ?1", otherStudentId.toString()))
    }

    @Test
    fun overlappingReminderRunsQueueOneEvent() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c211")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c212")
        val start = upcomingStart()
        open(instructorId, start.atZone(SCHOOL).dayOfWeek)

        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        holdFirstUseCase { reminders.execute() }

        assertEquals(1, types(appointmentId).count { it == "appointment.reminder.due" })
        assertTrue(reminderAt(appointmentId).isNotEmpty())
    }

    @Test
    fun aReminderQueuedForAMovedLessonIsSuppressed() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c221")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c222")
        val start = upcomingStart()
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        reminders.execute()
        val moved = start.plus(Duration.ofHours(3))
        committed {
            reschedule.execute(AppointmentId(appointmentId), moved, moved.plus(Duration.ofHours(1)))
            appointmentId
        }

        relay().drain()

        assertNull(stamp(appointmentId, "appointment.reminder.due", "published_at"))
        assertTrue(stamp(appointmentId, "appointment.reminder.due", "suppressed_at") != null)
    }

    @Test
    fun aReminderQueuedForACancelledLessonIsSuppressed() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c231")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c232")
        val start = upcomingStart()
        open(instructorId, start.atZone(SCHOOL).dayOfWeek)
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        reminders.execute()
        committed {
            cancel.execute(AppointmentId(appointmentId))
            appointmentId
        }

        relay().drain()

        assertNull(stamp(appointmentId, "appointment.reminder.due", "published_at"))
        assertTrue(stamp(appointmentId, "appointment.reminder.due", "suppressed_at") != null)
    }

    @Test
    fun anAlreadyStartedLessonIsNotQueued() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c241")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c242")
        val start = Instant.now().minus(Duration.ofMinutes(30)).truncatedTo(ChronoUnit.MINUTES)
        val end = start.plus(Duration.ofHours(1))
        listOf(start, end).map { it.atZone(SCHOOL).dayOfWeek }.distinct().forEach { open(instructorId, it) }
        val appointmentId = committed { book.execute(studentId, instructorId, start, end, "School gate").id.value }

        reminders.execute()

        assertEquals("", reminderAt(appointmentId))
        assertEquals(emptyList<String>(), types(appointmentId).filter { it == "appointment.reminder.due" })
    }

    @Test
    fun aRescheduledLessonQueuesAReminderForTheNewStart() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c271")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c272")
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val start = upcomingStart()
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        reminders.execute()
        val moved = start.plus(Duration.ofHours(2))
        committed {
            reschedule.execute(AppointmentId(appointmentId), moved, moved.plus(Duration.ofHours(1)))
            appointmentId
        }

        reminders.execute()

        assertEquals(2, types(appointmentId).count { it == "appointment.reminder.due" })
        val secondStart =
            query(
                "SELECT payload->>'startAt' FROM outbox_events WHERE payload->>'appointmentId' = ?1 AND event_type = 'appointment.reminder.due' ORDER BY id",
                appointmentId.toString(),
            ).last()
        assertEquals(moved, Instant.parse(secondStart))
    }

    @Test
    fun aLessonMovedBackToItsOriginalStartPublishesOnlyTheLatestReminder() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c2a1")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c2a2")
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val start = upcomingStart()
        val moved = start.plus(Duration.ofHours(2))
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        reminders.execute()
        committed {
            reschedule.execute(AppointmentId(appointmentId), moved, moved.plus(Duration.ofHours(1)))
            appointmentId
        }
        reminders.execute()
        committed {
            reschedule.execute(AppointmentId(appointmentId), start, start.plus(Duration.ofHours(1)))
            appointmentId
        }
        reminders.execute()

        relay().drain()

        val published =
            query(
                """
                SELECT payload->>'startAt' FROM outbox_events
                WHERE payload->>'appointmentId' = ?1 AND event_type = 'appointment.reminder.due' AND published_at IS NOT NULL
                ORDER BY id
                """.trimIndent(),
                appointmentId.toString(),
            )
        assertEquals(listOf(start), published.map { Instant.parse(it) })
    }

    @Test
    fun rescheduleCancelAndReminderRollBackWithTheirEvents() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c251")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c252")
        val reminderStudentId = UUID.fromString("00000000-0000-0000-0000-00000000c253")
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val start = upcomingStart()
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        val moved = start.plus(Duration.ofHours(2))

        forcedRollback { reschedule.execute(AppointmentId(appointmentId), moved, moved.plus(Duration.ofHours(1))) }
        assertEquals("CONFIRMED", statusOf(appointmentId))
        assertEquals(listOf("appointment.created"), types(appointmentId))

        forcedRollback { cancel.execute(AppointmentId(appointmentId)) }
        assertEquals("CONFIRMED", statusOf(appointmentId))
        assertEquals(listOf("appointment.created"), types(appointmentId))

        val reminderStart = start.plus(Duration.ofHours(4))
        val reminderId =
            committed {
                book
                    .execute(
                        reminderStudentId,
                        instructorId,
                        reminderStart,
                        reminderStart.plus(Duration.ofHours(1)),
                        "School gate",
                    ).id.value
            }
        forcedRollback { reminders.execute() }
        assertEquals("", reminderAt(reminderId))
        assertEquals(listOf("appointment.created"), types(reminderId))
    }

    @Test
    fun aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIds() {
        while (relay().drain() > 0) {
        }
        purgeQueue()
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c261")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c262")
        val remindedStudentId = UUID.fromString("00000000-0000-0000-0000-00000000c263")
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val start = upcomingStart()
        val changed =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        val moved = start.plus(Duration.ofHours(2))
        committed {
            reschedule.execute(AppointmentId(changed), moved, moved.plus(Duration.ofHours(1)))
            changed
        }
        committed {
            cancel.execute(AppointmentId(changed))
            changed
        }
        val reminded =
            committed { book.execute(remindedStudentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        reminders.execute()
        val expected =
            listOf(
                eventId(changed, "appointment.created"),
                eventId(changed, "appointment.rescheduled"),
                eventId(changed, "appointment.cancelled"),
                eventId(reminded, "appointment.reminder.due"),
            )
        purgeQueue()
        OutboxBrokerProxy.cut()
        var outageFailure: Throwable? = null
        try {
            assertEquals(0, relay().drain())
        } catch (failure: Throwable) {
            outageFailure = failure
        } finally {
            try {
                OutboxBrokerProxy.start()
            } catch (restart: Throwable) {
                if (outageFailure == null) outageFailure = restart else outageFailure.addSuppressed(restart)
            }
        }
        if (outageFailure != null) throw outageFailure
        expected.forEach { id ->
            assertNull(publishedAtEvent(id))
            assertEquals(id, UUID.fromString(query("SELECT event_id::text FROM outbox_events WHERE event_id = ?1", id).single()))
        }
        assertTrue(attempts(expected.first()) >= 1)

        val restarted = relay()
        var published = 0
        while (published < expected.size) {
            val batch = restarted.drain()
            if (batch == 0) break
            published += batch
        }
        assertTrue(published >= expected.size)
        val deliveries = takeMessages().associateBy { UUID.fromString(mapper.readTree(it.body).get("eventId").asText()) }
        expected.forEach { id -> assertContract(id, deliveries.getValue(id)) }
    }

    @Test
    fun theOutboxPublisherIsTheOnlyAppointmentPublisher() {
        val publishers = Arc.container().select(DomainEventPublisher::class.java)
        assertTrue(publishers.isResolvable && !publishers.isAmbiguous)
        assertTrue(publisher is OutboxEventPublisher)
    }

    @Test
    fun aFailedReminderIsSuppressedWhenTheLessonMovesBeforeRecovery() {
        while (relay().drain() > 0) {
        }
        purgeQueue()
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c291")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c292")
        DayOfWeek.entries.forEach { open(instructorId, it) }
        val start = upcomingStart()
        val appointmentId =
            committed { book.execute(studentId, instructorId, start, start.plus(Duration.ofHours(1)), "School gate").id.value }
        assertTrue(relay().drain() >= 1)
        purgeQueue()
        reminders.execute()
        val reminderId = eventId(appointmentId, "appointment.reminder.due")

        OutboxBrokerProxy.cut()
        var outageFailure: Throwable? = null
        try {
            assertEquals(0, relay().drain())
        } catch (failure: Throwable) {
            outageFailure = failure
        } finally {
            try {
                OutboxBrokerProxy.start()
            } catch (restart: Throwable) {
                if (outageFailure == null) outageFailure = restart else outageFailure.addSuppressed(restart)
            }
        }
        if (outageFailure != null) throw outageFailure
        assertNull(publishedAtEvent(reminderId))
        assertEquals(1, attempts(reminderId))

        val moved = start.plus(Duration.ofHours(2))
        committed {
            reschedule.execute(AppointmentId(appointmentId), moved, moved.plus(Duration.ofHours(1)))
            appointmentId
        }
        val rescheduledId = eventId(appointmentId, "appointment.rescheduled")
        var published = 0
        while (publishedAtEvent(rescheduledId) == null && published < 10) {
            val batch = relay().drain()
            if (batch == 0) break
            published += batch
        }

        assertNull(publishedAtEvent(reminderId))
        assertTrue(stamp(appointmentId, "appointment.reminder.due", "suppressed_at") != null)
        val deliveries = takeMessages().associateBy { UUID.fromString(mapper.readTree(it.body).get("eventId").asText()) }
        assertEquals(null, deliveries[reminderId])
        assertContract(rescheduledId, deliveries.getValue(rescheduledId))
    }

    @Test
    fun aLessonEndingAtLocalMidnightCanBeBooked() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c281")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c282")
        val start = ZonedDateTime.of(2026, 12, 14, 23, 0, 0, 0, SCHOOL).toInstant()
        val end = ZonedDateTime.of(2026, 12, 15, 0, 0, 0, 0, SCHOOL).toInstant()
        open(instructorId, DayOfWeek.MONDAY)
        open(instructorId, DayOfWeek.TUESDAY)

        val appointmentId = committed { book.execute(studentId, instructorId, start, end, "School gate").id.value }

        assertEquals(listOf("appointment.created"), types(appointmentId))
    }

    private fun openMonday(instructorId: UUID) = open(instructorId, DayOfWeek.MONDAY)

    private fun open(
        instructorId: UUID,
        day: DayOfWeek,
    ) {
        committed {
            availability.execute(instructorId, day, LocalTime.MIDNIGHT, LocalTime.of(23, 59, 59, 999_999_999))
            instructorId
        }
    }

    private fun upcomingStart(): Instant {
        var start = ZonedDateTime.now(SCHOOL).plusHours(2).truncatedTo(ChronoUnit.HOURS)
        if (start.hour >= 22) start = start.plusDays(1).withHour(10)
        return start.toInstant()
    }

    private fun holdFirstUseCase(work: () -> Unit) {
        val release = CountDownLatch(1)
        val claimed = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val held =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        work()
                        claimed.countDown()
                        if (!release.await(20, TimeUnit.SECONDS)) throw IllegalStateException("holder was never released")
                    }
                }
            assertTrue(claimed.await(20, TimeUnit.SECONDS))
            val second = Executors.newSingleThreadExecutor()
            var secondFailed: Throwable? = null
            try {
                second.submit { work() }.get(5, TimeUnit.SECONDS)
            } catch (failure: Throwable) {
                secondFailed = failure
            } finally {
                release.countDown()
                second.shutdownNow()
            }
            held.get(20, TimeUnit.SECONDS)
            if (secondFailed != null) throw secondFailed
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private fun reminderAt(appointmentId: UUID): String =
        query("SELECT COALESCE(reminder_sent_at::text, '') FROM appointments WHERE id = ?1", appointmentId).single()!!

    private fun relay() = OutboxRelay(repository, sender, eligibility, mapper, Duration.ofSeconds(5), 20, Duration.ZERO, Duration.ZERO)

    private fun stamp(
        appointmentId: UUID,
        eventType: String,
        column: String,
    ): String? =
        query(
            "SELECT $column::text FROM outbox_events WHERE payload->>'appointmentId' = ?1 AND event_type = ?2",
            appointmentId.toString(),
            eventType,
        ).singleOrNull()

    private fun committed(work: () -> UUID): UUID = QuarkusTransaction.requiringNew().call(work)

    private fun forcedRollback(work: () -> Unit) {
        val failed =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    work()
                    throw IllegalStateException("roll back")
                }
            }
        assertEquals("roll back", failed.exceptionOrNull()?.message)
    }

    private fun statusOf(appointmentId: UUID): String = query("SELECT status FROM appointments WHERE id = ?1", appointmentId).single()!!

    private fun eventId(
        appointmentId: UUID,
        eventType: String,
    ): UUID =
        UUID.fromString(
            query(
                "SELECT event_id::text FROM outbox_events WHERE payload->>'appointmentId' = ?1 AND event_type = ?2 ORDER BY id",
                appointmentId.toString(),
                eventType,
            ).single(),
        )

    private fun publishedAtEvent(eventId: UUID): String? =
        query("SELECT published_at::text FROM outbox_events WHERE event_id = ?1", eventId).singleOrNull()

    private fun attempts(eventId: UUID): Int =
        query("SELECT attempts::text FROM outbox_events WHERE event_id = ?1", eventId).single()!!.toInt()

    private fun exchange() = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java)

    private fun purgeQueue() {
        channel { it.queuePurge("${exchange()}.appointments") }
    }

    private fun takeMessages(): List<Delivery> {
        val found = mutableListOf<Delivery>()
        channel { amqp ->
            var message = amqp.basicGet("${exchange()}.appointments", true)
            while (message != null) {
                found += Delivery(message.envelope.routingKey, message.props.deliveryMode, String(message.body))
                message = amqp.basicGet("${exchange()}.appointments", true)
            }
        }
        return found
    }

    private fun channel(action: (com.rabbitmq.client.Channel) -> Unit) {
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }

    private fun assertContract(
        eventId: UUID,
        delivery: Delivery,
    ) {
        val root = mapper.readTree(delivery.body)
        assertEquals(2, delivery.deliveryMode)
        assertEquals(root.get("eventType").asText(), delivery.routingKey)
        assertEquals(eventId.toString(), root.get("eventId").asText())
        val storedPayload = query("SELECT payload::text FROM outbox_events WHERE event_id = ?1", eventId).single()
        assertEquals(mapper.readTree(storedPayload), root.get("payload"))
    }

    private data class Delivery(
        val routingKey: String,
        val deliveryMode: Int,
        val body: String,
    )

    private companion object {
        val SCHOOL: ZoneId = ZoneId.of("America/New_York")
    }

    private fun types(appointmentId: UUID): List<String> =
        query("SELECT event_type FROM outbox_events WHERE payload->>'appointmentId' = ?1 ORDER BY id", appointmentId.toString())
            .map { it!! }

    private fun publishedAt(
        appointmentId: UUID,
        eventType: String,
    ): String? {
        val rows =
            query(
                "SELECT published_at::text FROM outbox_events WHERE payload->>'appointmentId' = ?1 AND event_type = ?2",
                appointmentId.toString(),
                eventType,
            )
        return rows.singleOrNull()
    }

    private fun count(
        sql: String,
        id: Any,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            (entityManager.createNativeQuery(sql).setParameter(1, id).singleResult as Number).toLong()
        }

    private fun query(
        sql: String,
        vararg params: Any,
    ): List<String?> =
        QuarkusTransaction.requiringNew().call {
            entityManager.clear()
            val native = entityManager.createNativeQuery(sql)
            params.forEachIndexed { index, value -> native.setParameter(index + 1, value) }
            @Suppress("UNCHECKED_CAST")
            (native.resultList as List<Any?>).map { it?.toString() }
        }
}
