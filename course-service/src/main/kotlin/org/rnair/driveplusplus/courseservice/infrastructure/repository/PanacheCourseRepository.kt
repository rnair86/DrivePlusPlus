package org.rnair.driveplusplus.courseservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import io.quarkus.panache.common.Sort
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import org.rnair.driveplusplus.courseservice.infrastructure.entities.CourseJpaEntity
import org.rnair.driveplusplus.courseservice.infrastructure.mappers.CourseMapper
import java.util.UUID

@ApplicationScoped
class PanacheCourseRepository :
    CourseRepository,
    PanacheRepositoryBase<CourseJpaEntity, UUID> {
    override fun save(course: Course): Course {
        val entity = CourseMapper.toEntity(course)
        val managed =
            if (findById(entity.id) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return CourseMapper.toDomain(managed)
    }

    override fun findByCourseId(id: CourseId): Course? = findById(id.value)?.let(CourseMapper::toDomain)

    override fun findByCourseIdForUpdate(id: CourseId): Course? =
        find("id", id.value)
            .withLock(LockModeType.PESSIMISTIC_WRITE)
            .firstResult()
            ?.let(CourseMapper::toDomain)

    override fun list(
        activeOnly: Boolean,
        type: CourseType?,
        page: PageRequest,
    ): PageResult<Course> {
        // The id breaks ties, so pages neither overlap nor skip.
        val order = Sort.by("title").and("id")
        val q =
            when {
                activeOnly && type != null -> find("active = true and courseType = ?1", order, type)
                activeOnly -> find("active = true", order)
                type != null -> find("courseType = ?1", order, type)
                else -> findAll(order)
            }
        return PageResult(
            q.page(page.page, page.size).list().map(CourseMapper::toDomain),
            page.page,
            page.size,
            q.count(),
        )
    }
}
