package org.rnair.driveplusplus.courseservice.core.repository

import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.SessionId

interface ClassSessionRepository {
    fun save(session: ClassSession): ClassSession

    fun findByBatchIdAndSessionId(
        batchId: BatchId,
        sessionId: SessionId,
    ): ClassSession?

    fun findByBatchIdAndSessionIdForUpdate(
        batchId: BatchId,
        sessionId: SessionId,
    ): ClassSession? // infra implements with SELECT ... FOR UPDATE

    fun listByBatch(batchId: BatchId): List<ClassSession>
}
