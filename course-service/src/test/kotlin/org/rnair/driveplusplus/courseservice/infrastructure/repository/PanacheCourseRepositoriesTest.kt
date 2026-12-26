package org.rnair.driveplusplus.courseservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSession
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudent
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.SetCourseActive
import org.rnair.driveplusplus.courseservice.core.exceptions.InactiveCourseException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotPlannedException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentStatus
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
// Disposable schema so committed outbox rows stay invisible to the docker course-service relay polling the shared DB.
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class PanacheCourseRepositoriesTest {
    @Inject
    lateinit var setCourseActive: SetCourseActive

    @Inject
    lateinit var enroll: EnrollStudent

    @Inject
    lateinit var scheduleSession: ScheduleSession

    @Inject
    lateinit var rescheduleSession: RescheduleSession

    @Inject
    lateinit var cancelSession: CancelSession

    @Test
    @TestTransaction
    fun listsBatchesByCourseInstructorAndStatus() {
        val courses = PanacheCourseRepository()
        val batches = PanacheClassBatchRepository()
        val course = courses.save(course("Theory"))
        val other = courses.save(course("Practical", CourseType.PRACTICAL))
        val instructorId = UUID.randomUUID()
        val matching =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    course.id,
                    instructorId,
                    LocalDate.of(2026, 11, 2),
                    LocalDate.of(2026, 12, 11),
                    10,
                    BatchStatus.SCHEDULED,
                ),
            )
        batches.save(
            ClassBatch(
                BatchId(UUID.randomUUID()),
                other.id,
                UUID.randomUUID(),
                LocalDate.of(2026, 11, 2),
                LocalDate.of(2026, 12, 11),
                10,
                BatchStatus.CANCELLED,
            ),
        )

        val byCourse = batches.list(course.id, null, null, PageRequest(0, 20))
        val byInstructor = batches.list(null, instructorId, null, PageRequest(0, 20))
        val byStatus = batches.list(null, null, BatchStatus.CANCELLED, PageRequest(0, 20))

        assertEquals(listOf(matching.id), byCourse.items.map { it.id })
        assertEquals(listOf(matching.id), byInstructor.items.map { it.id })
        assertEquals(BatchStatus.CANCELLED, byStatus.items.single().status)
        assertEquals(other.id, byStatus.items.single().courseId)
    }

    @Test
    @TestTransaction
    fun activeEnrollmentCountsIgnoreWithdrawnRows() {
        val courses = PanacheCourseRepository()
        val batches = PanacheClassBatchRepository()
        val enrollments = PanacheEnrollmentRepository()
        val course = courses.save(course("Combo", CourseType.COMBO))
        val batch =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    course.id,
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 2),
                    LocalDate.of(2026, 12, 11),
                ),
            )
        val studentId = UUID.randomUUID()
        val enrollment = enrollments.save(Enrollment.create(studentId, batch.id))

        assertEquals(1, enrollments.countActiveForBatch(batch.id))
        assertTrue(enrollments.existsActive(studentId, batch.id))

        enrollments.updateStatus(enrollment.id, EnrollmentStatus.WITHDRAWN)

        assertEquals(0, enrollments.countActiveForBatch(batch.id))
        assertFalse(enrollments.existsActive(studentId, batch.id))
    }

    @Test
    @TestTransaction
    fun activeStudentIdsExcludeWithdrawnAndCompleted() {
        val courses = PanacheCourseRepository()
        val batches = PanacheClassBatchRepository()
        val enrollments = PanacheEnrollmentRepository()
        val course = courses.save(course("Roster"))
        val batch =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    course.id,
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 2),
                    LocalDate.of(2026, 12, 11),
                ),
            )
        val activeId = UUID.fromString("00000000-0000-0000-0000-000000004201")
        val laterActiveId = UUID.fromString("00000000-0000-0000-0000-000000004202")
        val withdrawn = enrollments.save(Enrollment.create(UUID.randomUUID(), batch.id))
        enrollments.save(Enrollment.create(laterActiveId, batch.id))
        enrollments.save(Enrollment.create(activeId, batch.id))
        val completed = enrollments.save(Enrollment.create(UUID.randomUUID(), batch.id))
        enrollments.updateStatus(withdrawn.id, EnrollmentStatus.WITHDRAWN)
        enrollments.updateStatus(completed.id, EnrollmentStatus.COMPLETED)

        assertEquals(listOf(activeId, laterActiveId), enrollments.listActiveStudentIds(batch.id))
    }

    @Test
    @TestTransaction
    fun savingAnExistingCourseUpdatesItInsteadOfInsertingAgain() {
        val courses = PanacheCourseRepository()
        val saved = courses.save(course("Theory"))

        val updated = courses.save(saved.copy(title = "Updated theory"))

        assertEquals("Updated theory", courses.findByCourseId(saved.id)?.title)
        assertEquals(saved.id, updated.id)
        assertEquals(1, courses.list(false, null, PageRequest(0, 100)).items.count { it.id == saved.id })
    }

    @Test
    @TestTransaction
    fun coursesPageByTitleThenId() {
        val courses = PanacheCourseRepository()
        val saved =
            listOf("Delta" to 1, "Bravo" to 3, "Charlie" to 4, "Bravo" to 2, "Alpha" to 5)
                .map { (title, n) -> courses.save(course(title).copy(id = CourseId(UUID(0, n.toLong())))) }
        val expected = listOf(5L, 2L, 3L, 4L, 1L).map { CourseId(UUID(0, it)) }
        val ids = saved.map { it.id }.toSet()

        for (type in listOf(null, CourseType.THEORY)) {
            for (activeOnly in listOf(false, true)) {
                val paged = everyPage { courses.list(activeOnly, type, it) }.map { it.id }.filter { it in ids }
                assertEquals(expected, paged, "activeOnly=$activeOnly type=$type")
            }
        }
    }

    @Test
    @TestTransaction
    fun batchesPageByStartDateThenId() {
        val batches = PanacheClassBatchRepository()
        val course = PanacheCourseRepository().save(course("Ordering"))
        val instructorId = UUID.randomUUID()
        listOf(20 to 1, 5 to 3, 9 to 4, 5 to 2, 1 to 5).forEach { (day, n) ->
            val start = LocalDate.of(2026, 11, day)
            batches.save(ClassBatch(BatchId(UUID(0, n.toLong())), course.id, instructorId, start, start.plusDays(30)))
        }
        val expected = listOf(5L, 2L, 3L, 4L, 1L).map { BatchId(UUID(0, it)) }

        val byCourse = everyPage { batches.list(course.id, null, BatchStatus.SCHEDULED, it) }
        val unfiltered = everyPage { batches.list(null, null, null, it) }.filter { it.courseId == course.id }

        assertEquals(expected, byCourse.map { it.id })
        assertEquals(expected, unfiltered.map { it.id })
    }

    @Test
    @TestTransaction
    fun sessionsListByDateStartTimeThenId() {
        val courses = PanacheCourseRepository()
        val batches = PanacheClassBatchRepository()
        val sessions = PanacheClassSessionRepository()
        val course = courses.save(course("Session ordering"))
        val batch =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    course.id,
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 1),
                    LocalDate.of(2026, 11, 30),
                ),
            )
        listOf(
            Triple(LocalDate.of(2026, 11, 10), LocalTime.of(9, 0), 1L),
            Triple(LocalDate.of(2026, 11, 5), LocalTime.of(14, 0), 2L),
            Triple(LocalDate.of(2026, 11, 5), LocalTime.of(9, 0), 4L),
            Triple(LocalDate.of(2026, 11, 5), LocalTime.of(9, 0), 3L),
            Triple(LocalDate.of(2026, 11, 2), LocalTime.of(16, 0), 5L),
        ).forEach { (date, start, n) ->
            sessions.save(
                ClassSession(
                    SessionId(UUID(0, n)),
                    batch.id,
                    date,
                    start,
                    start.plusHours(2),
                    null,
                ),
            )
        }
        val expected = listOf(5L, 3L, 4L, 2L, 1L).map { SessionId(UUID(0, it)) }

        assertEquals(expected, sessions.listByBatch(batch.id).map { it.id })
    }

    private fun <T> everyPage(list: (PageRequest) -> PageResult<T>): List<T> {
        val first = list(PageRequest(0, 2))
        val pages = (first.totalElements + 1) / 2
        return first.items + (1 until pages.toInt()).flatMap { list(PageRequest(it, 2)).items }
    }

    @Test
    fun enrollmentWaitsForAnOpenDeactivationAndRejectsWhenItCommits() {
        val saved = committed { PanacheCourseRepository().save(course("Open theory")) }
        val batch =
            committed {
                PanacheClassBatchRepository().save(
                    ClassBatch(
                        BatchId(UUID.randomUUID()),
                        saved.id,
                        UUID.randomUUID(),
                        LocalDate.of(2026, 11, 2),
                        LocalDate.of(2026, 12, 11),
                        8,
                        BatchStatus.SCHEDULED,
                    ),
                )
            }
        val studentId = UUID.randomUUID()
        try {
            val outcome =
                whileDeactivationHeld(saved) {
                    enroll.execute(studentId, batch.id)
                }

            assertTrue(outcome.exceptionOrNull() is InactiveCourseException, outcome.toString())
            assertEquals(0L, count("SELECT count(*) FROM enrollments WHERE student_id = ?1", studentId))
            assertEquals(
                0L,
                count(
                    "SELECT count(*) FROM outbox_events WHERE event_type = 'course.enrollment.created' AND payload->>'studentId' = ?1",
                    studentId.toString(),
                ),
            )
        } finally {
            committed {
                val em = PanacheCourseRepository().getEntityManager()
                em
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'studentId' = ?1")
                    .setParameter(1, studentId.toString())
                    .executeUpdate()
                em.createNativeQuery("DELETE FROM enrollments WHERE batch_id = ?1").setParameter(1, batch.id.value).executeUpdate()
                em.createNativeQuery("DELETE FROM class_batches WHERE id = ?1").setParameter(1, batch.id.value).executeUpdate()
                em.createNativeQuery("DELETE FROM courses WHERE id = ?1").setParameter(1, saved.id.value).executeUpdate()
            }
        }
    }

    @Test
    @TestTransaction
    fun lockedBatchReadReturnsThePersistedStatus() {
        val courses = PanacheCourseRepository()
        val batches = PanacheClassBatchRepository()
        val course = courses.save(course("Closed batch"))
        val saved =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    course.id,
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 2),
                    LocalDate.of(2026, 12, 11),
                    8,
                    BatchStatus.COMPLETED,
                ),
            )
        val em = batches.getEntityManager()
        em.flush()
        em.clear()

        assertEquals(BatchStatus.COMPLETED, batches.findByIdForUpdate(saved.id)?.status)
    }

    @Test
    fun concurrentCancelAndRescheduleNeverPublishesRescheduleForCancelledSession() {
        val saved = committed { PanacheCourseRepository().save(course("Race theory")) }
        val batch =
            committed {
                PanacheClassBatchRepository().save(
                    ClassBatch(
                        BatchId(UUID.randomUUID()),
                        saved.id,
                        UUID.randomUUID(),
                        LocalDate.of(2026, 11, 2),
                        LocalDate.of(2026, 12, 11),
                        8,
                        BatchStatus.SCHEDULED,
                    ),
                )
            }
        var sessionIdValue: UUID? = null
        try {
            val session =
                committed {
                    scheduleSession.execute(batch.id, LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), null)
                }
            sessionIdValue = session.id.value
            val holderPid = CompletableFuture<Int>()
            val waiterPid = CompletableFuture<Int>()
            val release = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val held =
                    executor.submit {
                        try {
                            QuarkusTransaction.requiringNew().run {
                                cancelSession.execute(batch.id, session.id)
                                PanacheClassSessionRepository().getEntityManager().flush()
                                holderPid.complete(backendPid())
                                if (!release.await(30, TimeUnit.SECONDS)) throw AssertionError("cancellation was never released")
                            }
                        } catch (failure: Throwable) {
                            holderPid.completeExceptionally(failure)
                            throw failure
                        }
                    }
                val pid = holderPid.get(20, TimeUnit.SECONDS)
                val waiter =
                    executor.submit<Result<Unit>> {
                        try {
                            QuarkusTransaction.requiringNew().run {
                                if (!waiterPid.isDone) waiterPid.complete(backendPid())
                                rescheduleSession.execute(
                                    batch.id,
                                    session.id,
                                    LocalDate.of(2026, 11, 10),
                                    LocalTime.of(13, 0),
                                    LocalTime.of(15, 0),
                                )
                            }
                            Result.success(Unit)
                        } catch (failure: Throwable) {
                            if (!waiterPid.isDone) waiterPid.completeExceptionally(failure)
                            Result.failure(failure)
                        }
                    }
                val waiting = waiterPid.get(20, TimeUnit.SECONDS)
                var blocked = false
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (System.nanoTime() < deadline) {
                    if (waiter.isDone) break
                    if (holderBlocks(pid, waiting)) {
                        blocked = true
                        break
                    }
                    Thread.sleep(20)
                }
                try {
                    assertTrue(blocked, "reschedule finished without waiting for the cancellation lock")
                } finally {
                    release.countDown()
                }
                held.get(30, TimeUnit.SECONDS)

                val rescheduleResult = waiter.get(30, TimeUnit.SECONDS)
                assertTrue(
                    rescheduleResult.exceptionOrNull() is SessionNotPlannedException,
                    rescheduleResult.toString(),
                )
                val stored =
                    committed {
                        PanacheClassSessionRepository().findByBatchIdAndSessionId(batch.id, session.id)
                    }
                assertEquals(SessionStatus.CANCELLED, stored?.status)
                assertEquals(LocalDate.of(2026, 11, 3), stored?.sessionDate)
                assertEquals(LocalTime.of(9, 0), stored?.startTime)
                assertEquals(LocalTime.of(11, 0), stored?.endTime)
                assertEquals(0, countBySessionEvent(session.id.value.toString(), "class.session.rescheduled"))
                assertEquals(1, countBySessionEvent(session.id.value.toString(), "class.session.cancelled"))
            } finally {
                release.countDown()
                executor.shutdownNow()
            }
        } finally {
            committed {
                val em = PanacheCourseRepository().getEntityManager()
                em
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'sessionId' = ?1")
                    .setParameter(1, sessionIdValue.toString())
                    .executeUpdate()
                em.createNativeQuery("DELETE FROM class_sessions WHERE batch_id = ?1").setParameter(1, batch.id.value).executeUpdate()
                em.createNativeQuery("DELETE FROM class_batches WHERE id = ?1").setParameter(1, batch.id.value).executeUpdate()
                em.createNativeQuery("DELETE FROM courses WHERE id = ?1").setParameter(1, saved.id.value).executeUpdate()
            }
        }
    }

    private fun countBySessionEvent(
        sessionId: String,
        eventType: String,
    ): Long =
        committed {
            PanacheCourseRepository()
                .getEntityManager()
                .createNativeQuery(
                    "SELECT count(*) FROM outbox_events WHERE payload->>'sessionId' = ?1 AND event_type = ?2",
                ).setParameter(1, sessionId)
                .setParameter(2, eventType)
                .singleResult as Number
        }.toLong()

    private fun course(
        title: String,
        type: CourseType = CourseType.THEORY,
    ) = Course(
        id = CourseId(UUID.randomUUID()),
        title = title,
        description = title,
        courseType = type,
        durationHours = 10,
        price = BigDecimal("100.00"),
    )

    private fun <T> committed(work: () -> T): T = QuarkusTransaction.requiringNew().call(work)

    private fun count(
        sql: String,
        parameter: Any,
    ): Long =
        committed {
            PanacheCourseRepository()
                .getEntityManager()
                .createNativeQuery(sql)
                .setParameter(1, parameter)
                .singleResult as Number
        }.toLong()

    private fun whileDeactivationHeld(
        course: Course,
        waiter: () -> Unit,
    ): Result<Unit> {
        val executor = Executors.newFixedThreadPool(2)
        try {
            val holderPid = CompletableFuture<Int>()
            val waiterPid = CompletableFuture<Int>()
            val release = CountDownLatch(1)
            val held =
                executor.submit {
                    try {
                        QuarkusTransaction.requiringNew().run {
                            setCourseActive.execute(course.id, false)
                            PanacheCourseRepository().getEntityManager().flush()
                            holderPid.complete(backendPid())
                            if (!release.await(20, TimeUnit.SECONDS)) throw AssertionError("deactivation was never released")
                        }
                    } catch (failure: Throwable) {
                        holderPid.completeExceptionally(failure)
                        throw failure
                    }
                }
            val pid = holderPid.get(20, TimeUnit.SECONDS)
            val waiting =
                executor.submit<Result<Unit>> {
                    runCatching {
                        QuarkusTransaction.requiringNew().run {
                            waiterPid.complete(backendPid())
                            waiter()
                        }
                    }.onFailure { if (!waiterPid.isDone) waiterPid.completeExceptionally(it) }
                }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            val enrollmentPid = waiterPid.get(20, TimeUnit.SECONDS)
            while (System.nanoTime() < deadline) {
                if (waiting.isDone) throw AssertionError("enrollment finished without waiting for the course lock")
                if (holderBlocks(pid, enrollmentPid)) break
                Thread.sleep(20)
            }
            if (!holderBlocks(pid, enrollmentPid)) throw AssertionError("enrollment never waited for the course lock")
            release.countDown()
            held.get(20, TimeUnit.SECONDS)
            return waiting.get(20, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(20, TimeUnit.SECONDS)
        }
    }

    private fun backendPid(): Int =
        (PanacheCourseRepository().getEntityManager().createNativeQuery("select pg_backend_pid()").singleResult as Number).toInt()

    private fun holderBlocks(
        holderPid: Int,
        waiterPid: Int,
    ): Boolean =
        committed {
            PanacheCourseRepository()
                .getEntityManager()
                .createNativeQuery("select cast(?1 as int) = any(pg_blocking_pids(cast(?2 as int)))")
                .setParameter(1, holderPid)
                .setParameter(2, waiterPid)
                .singleResult as Boolean
        }
}
