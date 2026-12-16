package org.rnair.driveplusplus.testservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository
import org.rnair.driveplusplus.testservice.infrastructure.entities.TestScheduleJpaEntity
import org.rnair.driveplusplus.testservice.infrastructure.mappers.TestScheduleMapper
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@ApplicationScoped
class PanacheTestScheduleRepository :
    TestScheduleRepository,
    PanacheRepositoryBase<TestScheduleJpaEntity, UUID> {
    override fun save(test: TestSchedule): TestSchedule {
        val entity = TestScheduleMapper.toEntity(test)
        val managed =
            if (findById(entity.id) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return TestScheduleMapper.toDomain(managed)
    }

    override fun findByTestScheduleId(id: TestScheduleId) = findById(id.value)?.let(TestScheduleMapper::toDomain)

    // Refresh, not find: a managed entity would keep state that a bulk update in this transaction already changed.
    override fun lockByTestScheduleId(id: TestScheduleId): TestSchedule? {
        getEntityManager().flush()
        return findById(id.value)
            ?.also { getEntityManager().refresh(it, LockModeType.PESSIMISTIC_WRITE) }
            ?.let(TestScheduleMapper::toDomain)
    }

    override fun listByStudent(studentId: UUID) = find("studentId", studentId).list().map(TestScheduleMapper::toDomain)

    override fun findCompletedWithPendingResults() =
        find("status = ?1 and result = ?2 order by scheduledAt", TestScheduleStatus.COMPLETED, TestResult.PENDING)
            .list()
            .map(TestScheduleMapper::toDomain)

    override fun claimDueReminders(withinHours: Long): List<TestSchedule> {
        val entityManager = getEntityManager()
        entityManager.flush()
        val cutoff = Instant.now().plus(withinHours, ChronoUnit.HOURS)
        val claimed =
            entityManager
                .createNativeQuery(
                    """
                    UPDATE test_schedules AS test
                    SET reminder_sent_at = clock_timestamp()
                    FROM (
                        SELECT id FROM test_schedules
                        WHERE scheduled_at > clock_timestamp()
                          AND scheduled_at <= :cutoff
                          AND reminder_sent_at IS NULL
                          AND status IN ('SCHEDULED', 'RESCHEDULED')
                        ORDER BY id
                        FOR UPDATE SKIP LOCKED
                    ) AS due
                    WHERE test.id = due.id
                    RETURNING test.id
                    """.trimIndent(),
                ).setParameter("cutoff", cutoff)
                .resultList
        entityManager.clear()
        if (claimed.isEmpty()) return emptyList()
        return list("id in ?1", claimed.map { it as UUID }).map(TestScheduleMapper::toDomain)
    }

    override fun recordReminderEvent(
        id: TestScheduleId,
        eventId: UUID,
        scheduledStart: Instant,
    ): Boolean {
        val updated =
            getEntityManager()
                .createNativeQuery(
                    "UPDATE test_schedules SET reminder_event_id = ?1 WHERE id = ?2 AND scheduled_at = ?3 AND reminder_sent_at IS NOT NULL",
                ).setParameter(1, eventId)
                .setParameter(2, id.value)
                .setParameter(3, scheduledStart)
                .executeUpdate() == 1
        // The native update bypassed the persistence context; drop it so later reads reload the row.
        getEntityManager().clear()
        return updated
    }

    override fun updateStatus(
        id: TestScheduleId,
        status: TestScheduleStatus,
    ) {
        update("status = ?1 where id = ?2", status, id.value)
    }

    override fun recordResult(
        id: TestScheduleId,
        result: TestResult,
        notes: String?,
    ) {
        update(
            "result = ?1, resultNotes = ?2, status = ?3 where id = ?4",
            result,
            notes,
            TestScheduleStatus.COMPLETED,
            id.value,
        )
    }
}
