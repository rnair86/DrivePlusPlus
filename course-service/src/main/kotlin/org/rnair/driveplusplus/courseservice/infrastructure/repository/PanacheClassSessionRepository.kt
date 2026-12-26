package org.rnair.driveplusplus.courseservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import io.quarkus.panache.common.Sort
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.infrastructure.entities.ClassSessionJpaEntity
import org.rnair.driveplusplus.courseservice.infrastructure.mappers.ClassSessionMapper
import java.util.UUID

@ApplicationScoped
class PanacheClassSessionRepository :
    ClassSessionRepository,
    PanacheRepositoryBase<ClassSessionJpaEntity, UUID> {
    override fun save(session: ClassSession): ClassSession {
        val entity = ClassSessionMapper.toEntity(session)
        val managed =
            if (findById(entity.id) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return ClassSessionMapper.toDomain(managed)
    }

    override fun findByBatchIdAndSessionId(
        batchId: BatchId,
        sessionId: SessionId,
    ) = find("batchId = ?1 and id = ?2", batchId.value, sessionId.value)
        .list()
        .firstOrNull()
        ?.let(ClassSessionMapper::toDomain)

    override fun findByBatchIdAndSessionIdForUpdate(
        batchId: BatchId,
        sessionId: SessionId,
    ) = find("batchId = ?1 and id = ?2", batchId.value, sessionId.value)
        .withLock(LockModeType.PESSIMISTIC_WRITE)
        .firstResult()
        ?.let(ClassSessionMapper::toDomain)

    override fun listByBatch(batchId: BatchId) =
        find("batchId", Sort.by("sessionDate").and("startTime").and("id"), batchId.value)
            .list()
            .map(ClassSessionMapper::toDomain)
}
