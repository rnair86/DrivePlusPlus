package org.rnair.driveplusplus.appointmentservice.infrastructure.repository

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CompleteAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentFinalStateException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAppointmentIntervalException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.PrematureCompletionException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@QuarkusTest
class PanacheAppointmentRepositoryTest {
    @Inject
    lateinit var completeAppointmentUseCase: CompleteAppointmentUseCase

    @Inject
    lateinit var cancelAppointmentUseCase: CancelAppointmentUseCase

    @Inject
    lateinit var rescheduleAppointmentUseCase: RescheduleAppointmentUseCase

    @Test
    @TestTransaction
    fun overlapIgnoresCancelledRowsAndTheExcludedAppointment() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val booked = repo.save(appointment(instructorId, start, end))
        repo.save(appointment(instructorId, start, end, AppointmentStatus.CANCELLED))

        assertTrue(repo.overlapsExisting(instructorId, Instant.parse("2026-11-02T14:30:00Z"), Instant.parse("2026-11-02T15:30:00Z")))
        assertFalse(repo.overlapsExisting(instructorId, start, end, booked.id))
    }

    @Test
    @TestTransaction
    fun savingAnOverlappingAppointmentForTheSameInstructorIsRejected() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        repo.save(
            appointment(
                instructorId,
                Instant.parse("2026-11-02T14:00:00Z"),
                Instant.parse("2026-11-02T15:00:00Z"),
            ),
        )

        assertThrows<SlotConflictException> {
            repo.save(
                appointment(
                    instructorId,
                    Instant.parse("2026-11-02T14:30:00Z"),
                    Instant.parse("2026-11-02T15:30:00Z"),
                ),
            )
        }
    }

    @Test
    @TestTransaction
    fun savingWithEndNotAfterStartIsRejected() {
        val repo = PanacheAppointmentRepository()

        assertThrows<InvalidAppointmentIntervalException> {
            repo.save(
                appointment(
                    UUID.randomUUID(),
                    Instant.parse("2026-11-02T15:00:00Z"),
                    Instant.parse("2026-11-02T14:00:00Z"),
                ),
            )
        }
    }

    @Test
    @TestTransaction
    fun completingACancelledAppointmentWhoseSlotWasReusedIsRejectedAsSlotConflict() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val cancelled =
            repo.save(appointment(instructorId, start, end, AppointmentStatus.CANCELLED))
        repo.save(appointment(instructorId, start, end))

        assertThrows<SlotConflictException> {
            repo.updateStatus(cancelled.id, AppointmentStatus.COMPLETED)
        }
    }

    @Test
    fun overlappingSaveBlockedByAnOpenTransactionFailsWithSlotConflictWhenItCommits() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val firstInserted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondAttempting = CountDownLatch(1)
        val firstFailure = AtomicReference<Throwable>()
        val secondFailure = AtomicReference<Throwable>()

        val secondPid = AtomicReference<Int>()
        val first =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        repo.save(appointment(instructorId, start, end))
                        firstInserted.countDown()
                        releaseFirst.await(15, TimeUnit.SECONDS)
                    }
                } catch (t: Throwable) {
                    firstFailure.set(t)
                }
            }
        val second =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        secondPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        secondAttempting.countDown()
                        repo.save(
                            appointment(
                                instructorId,
                                Instant.parse("2026-11-02T14:30:00Z"),
                                Instant.parse("2026-11-02T15:30:00Z"),
                            ),
                        )
                    }
                } catch (t: Throwable) {
                    secondFailure.set(t)
                }
            }

        first.start()
        try {
            assertTrue(firstInserted.await(15, TimeUnit.SECONDS))
            second.start()
            assertTrue(secondAttempting.await(15, TimeUnit.SECONDS))
            awaitSecondTransactionBlocked(repo, secondPid.get())
            releaseFirst.countDown()
            first.join(15_000)
            second.join(15_000)

            assertEquals(null, firstFailure.get())
            assertTrue(secondFailure.get() is SlotConflictException, "expected SlotConflictException but was ${secondFailure.get()}")
            val stored =
                QuarkusTransaction.requiringNew().call {
                    repo.list(null, instructorId, null, null)
                }
            assertEquals(1, stored.size)
        } finally {
            releaseFirst.countDown()
            QuarkusTransaction.requiringNew().run {
                repo.list(null, instructorId, null, null).forEach { repo.findById(it.id.value)?.let(repo::delete) }
            }
        }
    }

    @Test
    fun secondLockingLoadWaitsForFirstTransactionAndThenSeesCommittedTerminalStatus() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val saved =
            QuarkusTransaction
                .requiringNew()
                .call {
                    repo.save(
                        appointment(
                            instructorId,
                            Instant.parse("2026-11-02T14:00:00Z"),
                            Instant.parse("2026-11-02T15:00:00Z"),
                        ),
                    )
                }

        val firstLocked = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondAttempting = CountDownLatch(1)
        val secondPid = AtomicReference<Int>()
        val secondStatus = AtomicReference<AppointmentStatus>()
        val firstFailure = AtomicReference<Throwable>()
        val secondFailure = AtomicReference<Throwable>()

        val first =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        repo.findByAppointmentIdForUpdate(saved.id)
                        firstLocked.countDown()
                        releaseFirst.await(15, TimeUnit.SECONDS)
                        repo.updateStatus(saved.id, AppointmentStatus.CANCELLED)
                    }
                } catch (t: Throwable) {
                    firstFailure.set(t)
                }
            }
        val second =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        secondPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        secondAttempting.countDown()
                        secondStatus.set(repo.findByAppointmentIdForUpdate(saved.id)?.status)
                    }
                } catch (t: Throwable) {
                    secondFailure.set(t)
                }
            }

        first.start()
        try {
            assertTrue(firstLocked.await(15, TimeUnit.SECONDS))
            second.start()
            assertTrue(secondAttempting.await(15, TimeUnit.SECONDS))
            awaitSecondTransactionBlocked(repo, secondPid.get())
            releaseFirst.countDown()
            first.join(15_000)
            second.join(15_000)

            assertEquals(null, firstFailure.get())
            assertEquals(null, secondFailure.get())
            assertEquals(AppointmentStatus.CANCELLED, secondStatus.get())
        } finally {
            releaseFirst.countDown()
            QuarkusTransaction.requiringNew().run {
                repo.list(null, instructorId, null, null).forEach { repo.findById(it.id.value)?.let(repo::delete) }
            }
        }
    }

    @Test
    fun completeWaitsForCompetingRescheduleAndThenRejectsPrematureCompletion() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val saved =
            QuarkusTransaction
                .requiringNew()
                .call {
                    repo.save(
                        appointment(
                            instructorId,
                            Instant.parse("2026-11-02T14:00:00Z"),
                            Instant.parse("2026-11-02T15:00:00Z"),
                        ),
                    )
                }
        val futureStart = Instant.now().plusSeconds(86400)
        val futureEnd = futureStart.plusSeconds(3600)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completerDone = CountDownLatch(1)
        val completerFailure = AtomicReference<Throwable>()
        val holderFailure = AtomicReference<Throwable>()

        val holderPid = AtomicReference<Int>()
        val holder =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        holderPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        repo.findByAppointmentIdForUpdate(saved.id)
                        locked.countDown()
                        release.await(15, TimeUnit.SECONDS)
                        repo.save(
                            saved.copy(
                                startAt = futureStart,
                                endAt = futureEnd,
                                status = AppointmentStatus.RESCHEDULED,
                            ),
                        )
                    }
                } catch (t: Throwable) {
                    holderFailure.set(t)
                }
            }
        val completerPid = AtomicReference<Int>()
        val completer =
            Thread {
                try {
                    // The use case joins this transaction, so completerPid is the exact
                    // backend that will block on the holder's row lock.
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        completerPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        completeAppointmentUseCase.execute(saved.id)
                    }
                } catch (t: Throwable) {
                    completerFailure.set(t)
                } finally {
                    completerDone.countDown()
                }
            }

        holder.start()
        try {
            assertTrue(locked.await(15, TimeUnit.SECONDS))
            completer.start()
            // Force the ordering on evidence, not timing: wait until the completer's own
            // backend is blocked by the holder, then release it. Completion is evaluated
            // only after the reschedule commits, against the new future end.
            awaitLockWaiter(repo, completerPid, holderPid.get())
            assertFalse(completerDone.await(1, TimeUnit.SECONDS))
            release.countDown()
            holder.join(15_000)
            completer.join(15_000)

            assertEquals(null, holderFailure.get())
            assertTrue(
                completerFailure.get() is PrematureCompletionException,
                "expected PrematureCompletionException but was ${completerFailure.get()}",
            )
            val stored =
                QuarkusTransaction
                    .requiringNew()
                    .call { repo.findByAppointmentId(saved.id) }
            assertEquals(AppointmentStatus.RESCHEDULED, stored?.status)
            // PostgreSQL rounds timestamptz to microseconds, so allow one microsecond of rounding.
            val endDriftNanos =
                kotlin.math.abs(
                    java.time.Duration
                        .between(futureEnd, stored?.endAt)
                        .toNanos(),
                )
            assertTrue(endDriftNanos <= 1000, "stored endAt drifted by ${endDriftNanos}ns from the rescheduled end")
        } finally {
            release.countDown()
            QuarkusTransaction.requiringNew().run {
                repo.list(null, instructorId, null, null).forEach { repo.findById(it.id.value)?.let(repo::delete) }
            }
        }
    }

    @Test
    fun rescheduleWaitingOnLockIsRejectedAfterCompetingCancelCommits() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val saved =
            QuarkusTransaction
                .requiringNew()
                .call {
                    repo.save(
                        appointment(
                            instructorId,
                            Instant.parse("2026-11-02T14:00:00Z"),
                            Instant.parse("2026-11-02T15:00:00Z"),
                        ),
                    )
                }
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reschedulerDone = CountDownLatch(1)
        val reschedulerFailure = AtomicReference<Throwable>()
        val holderFailure = AtomicReference<Throwable>()

        val holderPid = AtomicReference<Int>()
        val holder =
            Thread {
                try {
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        holderPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        repo.findByAppointmentIdForUpdate(saved.id)
                        locked.countDown()
                        release.await(15, TimeUnit.SECONDS)
                        repo.updateStatus(saved.id, AppointmentStatus.CANCELLED)
                    }
                } catch (t: Throwable) {
                    holderFailure.set(t)
                }
            }
        val reschedulerPid = AtomicReference<Int>()
        val rescheduler =
            Thread {
                try {
                    // The use case joins this transaction, so reschedulerPid is the exact
                    // backend that will block on the holder's row lock.
                    QuarkusTransaction.requiringNew().run {
                        @Suppress("UNCHECKED_CAST")
                        reschedulerPid.set(
                            repo
                                .getEntityManager()
                                .createNativeQuery("SELECT pg_backend_pid()")
                                .singleResult as Int,
                        )
                        rescheduleAppointmentUseCase.execute(
                            saved.id,
                            Instant.parse("2026-11-03T14:00:00Z"),
                            Instant.parse("2026-11-03T15:00:00Z"),
                        )
                    }
                } catch (t: Throwable) {
                    reschedulerFailure.set(t)
                } finally {
                    reschedulerDone.countDown()
                }
            }

        holder.start()
        try {
            assertTrue(locked.await(15, TimeUnit.SECONDS))
            rescheduler.start()
            // Forced ordering on lock evidence: the rescheduler's own backend is blocked
            // by the holder, so it is evaluated only after the cancel commits and must lose.
            awaitLockWaiter(repo, reschedulerPid, holderPid.get())
            assertFalse(reschedulerDone.await(1, TimeUnit.SECONDS))
            release.countDown()
            holder.join(15_000)
            rescheduler.join(15_000)

            assertEquals(null, holderFailure.get())
            assertTrue(
                reschedulerFailure.get() is AppointmentFinalStateException,
                "expected AppointmentFinalStateException but was ${reschedulerFailure.get()}",
            )
            val stored =
                QuarkusTransaction
                    .requiringNew()
                    .call { repo.findByAppointmentId(saved.id) }
            assertEquals(AppointmentStatus.CANCELLED, stored?.status)
            assertEquals(
                0L,
                QuarkusTransaction
                    .requiringNew()
                    .call {
                        (
                            repo
                                .getEntityManager()
                                .createNativeQuery(
                                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = ?1 " +
                                        "AND event_type = 'appointment.rescheduled'",
                                ).setParameter(1, saved.id.value.toString())
                                .singleResult as Number
                        ).toLong()
                    },
            )
        } finally {
            release.countDown()
            QuarkusTransaction.requiringNew().run {
                repo.list(null, instructorId, null, null).forEach { repo.findById(it.id.value)?.let(repo::delete) }
            }
        }
    }

    @Test
    fun rolledBackCancelLeavesStatusAndOutboxUnchanged() {
        val repo = PanacheAppointmentRepository()
        val instructorId = UUID.randomUUID()
        val saved =
            QuarkusTransaction
                .requiringNew()
                .call {
                    repo.save(
                        appointment(
                            instructorId,
                            Instant.parse("2026-11-02T14:00:00Z"),
                            Instant.parse("2026-11-02T15:00:00Z"),
                        ),
                    )
                }
        try {
            val cancelReturned =
                java.util.concurrent.atomic
                    .AtomicBoolean(false)
            val thrown =
                assertThrows<RuntimeException> {
                    QuarkusTransaction.requiringNew().run {
                        // The real cancel use case joins this outer transaction; rolling it
                        // back must discard both its status change and its outbox event.
                        cancelAppointmentUseCase.execute(saved.id)
                        cancelReturned.set(true)
                        throw RuntimeException("forced rollback")
                    }
                }
            assertTrue(cancelReturned.get(), "cancel use case must succeed before the forced rollback")
            assertEquals("forced rollback", thrown.message)

            val stored =
                QuarkusTransaction
                    .requiringNew()
                    .call { repo.findByAppointmentId(saved.id) }
            assertEquals(AppointmentStatus.CONFIRMED, stored?.status)
            assertEquals(
                0L,
                QuarkusTransaction
                    .requiringNew()
                    .call {
                        (
                            repo
                                .getEntityManager()
                                .createNativeQuery(
                                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = ?1 " +
                                        "AND event_type = 'appointment.cancelled'",
                                ).setParameter(1, saved.id.value.toString())
                                .singleResult as Number
                        ).toLong()
                    },
            )
        } finally {
            QuarkusTransaction.requiringNew().run {
                repo.list(null, instructorId, null, null).forEach { repo.findById(it.id.value)?.let(repo::delete) }
            }
        }
    }

    @Test
    @TestTransaction
    fun listsAppointmentsByStudentInstructorAndStartWindow() {
        val repo = PanacheAppointmentRepository()
        val studentId = UUID.randomUUID()
        val instructorId = UUID.randomUUID()
        val matching =
            repo.save(
                appointment(
                    instructorId,
                    Instant.parse("2026-11-02T14:00:00Z"),
                    Instant.parse("2026-11-02T15:00:00Z"),
                    studentId = studentId,
                ),
            )
        repo.save(
            appointment(
                UUID.randomUUID(),
                Instant.parse("2026-12-01T14:00:00Z"),
                Instant.parse("2026-12-01T15:00:00Z"),
            ),
        )

        val listed =
            repo.list(
                studentId,
                instructorId,
                Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-30T00:00:00Z"),
            )

        assertEquals(listOf(matching.id), listed.map { it.id })
    }

    @Test
    @TestTransaction
    fun claimDueRemindersTakesUpcomingConfirmedAndRescheduledAppointmentsOnlyOnce() {
        val repo = PanacheAppointmentRepository()
        val now = Instant.now()

        fun due(
            startAt: Instant,
            status: AppointmentStatus = AppointmentStatus.CONFIRMED,
        ) = appointment(UUID.randomUUID(), startAt, startAt.plusSeconds(3600), status)
        val confirmed = repo.save(due(now.plusSeconds(3600)))
        val rescheduled = repo.save(due(now.plusSeconds(7200), AppointmentStatus.RESCHEDULED))
        val justInsideWindow = repo.save(due(now.plusSeconds(24 * 3600 - 60)))
        val past = repo.save(due(now.minusSeconds(3600)))
        val completed = repo.save(due(now.plusSeconds(3600), AppointmentStatus.COMPLETED))
        val cancelled = repo.save(due(now.plusSeconds(3600), AppointmentStatus.CANCELLED))
        val outsideWindow = repo.save(due(now.plusSeconds(25 * 3600)))
        val alreadyReminded =
            repo.save(due(now.plusSeconds(3600)).copy(reminderSentAt = Instant.parse("2026-10-01T00:00:00Z")))
        val fixtures =
            setOf(
                confirmed.id,
                rescheduled.id,
                justInsideWindow.id,
                past.id,
                completed.id,
                cancelled.id,
                outsideWindow.id,
                alreadyReminded.id,
            )
        val expected = setOf(confirmed.id, rescheduled.id, justInsideWindow.id)

        val claimed =
            repo
                .claimDueReminders(24)
                .map { it.id }
                .filter { it in fixtures }
                .toSet()

        assertEquals(expected, claimed)
        assertEquals(
            emptySet<AppointmentId>(),
            repo
                .claimDueReminders(24)
                .map { it.id }
                .filter { it in fixtures }
                .toSet(),
        )
    }

    @Test
    @TestTransaction
    fun recordingAReminderEventForAStaleScheduleLeavesTheAppointmentUntouched() {
        val repo = PanacheAppointmentRepository()
        val start = Instant.now().plusSeconds(3600)
        val reminded =
            repo.save(
                appointment(UUID.randomUUID(), start, start.plusSeconds(3600))
                    .copy(reminderSentAt = Instant.parse("2026-10-01T00:00:00Z")),
            )
        val staleEventId = UUID.randomUUID()
        // The claimed schedule comes back from the database, whose timestamps carry
        // microsecond precision; compare against the stored start, not the in-memory one.
        val storedStart = repo.findByAppointmentId(reminded.id)!!.startAt

        assertFalse(repo.recordReminderEvent(reminded.id, staleEventId, storedStart.plusSeconds(3600)))
        assertEquals(null, repo.findByAppointmentId(reminded.id)?.reminderEventId)

        val currentEventId = UUID.randomUUID()
        assertTrue(repo.recordReminderEvent(reminded.id, currentEventId, storedStart))
        assertEquals(currentEventId, repo.findByAppointmentId(reminded.id)?.reminderEventId)
    }

    @Test
    @TestTransaction
    fun saveUpdatesAnExistingAppointment() {
        val repo = PanacheAppointmentRepository()
        val saved =
            repo.save(
                appointment(
                    UUID.randomUUID(),
                    Instant.parse("2026-11-02T14:00:00Z"),
                    Instant.parse("2026-11-02T15:00:00Z"),
                ),
            )
        val newStart = Instant.parse("2026-11-03T14:00:00Z")

        val updated =
            repo.save(
                saved.copy(
                    startAt = newStart,
                    endAt = Instant.parse("2026-11-03T15:00:00Z"),
                    status = AppointmentStatus.RESCHEDULED,
                ),
            )

        assertEquals(newStart, repo.findByAppointmentId(saved.id)?.startAt)
        assertEquals(AppointmentStatus.RESCHEDULED, updated.status)
    }

    private fun awaitLockWaiter(
        repo: PanacheAppointmentRepository,
        waiterPid: AtomicReference<Int>,
        holderPid: Int,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            val waiter = waiterPid.get()
            if (waiter != null) {
                val blocked =
                    QuarkusTransaction.requiringNew().call {
                        (
                            repo
                                .getEntityManager()
                                .createNativeQuery(
                                    "SELECT COUNT(*) FROM pg_stat_activity WHERE pid = ?1 " +
                                        "AND wait_event = 'transactionid' AND ?2 = ANY (pg_blocking_pids(pid))",
                                ).setParameter(1, waiter)
                                .setParameter(2, holderPid)
                                .singleResult as Number
                        ).toLong()
                    }
                if (blocked > 0) return
            }
            Thread.sleep(100)
        }
        throw AssertionError("competing backend was never observed blocked by the holder")
    }

    private fun awaitSecondTransactionBlocked(
        repo: PanacheAppointmentRepository,
        pid: Int,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val waitEvent =
                QuarkusTransaction.requiringNew().call {
                    repo
                        .getEntityManager()
                        .createNativeQuery("SELECT wait_event FROM pg_stat_activity WHERE pid = ?1")
                        .setParameter(1, pid)
                        .singleResult
                        ?.toString()
                }
            if (waitEvent == "transactionid") return
            Thread.sleep(100)
        }
        throw AssertionError("second transaction (pid $pid) never blocked on the first transaction")
    }

    private fun appointment(
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        status: AppointmentStatus = AppointmentStatus.CONFIRMED,
        studentId: UUID = UUID.randomUUID(),
    ) = Appointment(
        id = AppointmentId(UUID.randomUUID()),
        studentId = studentId,
        instructorId = instructorId,
        vehicleId = null,
        startAt = startAt,
        endAt = endAt,
        pickupLocation = null,
        status = status,
    )
}
