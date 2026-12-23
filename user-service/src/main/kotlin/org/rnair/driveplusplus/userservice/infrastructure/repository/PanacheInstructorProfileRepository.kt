package org.rnair.driveplusplus.userservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.InstructorView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.infrastructure.entities.InstructorProfileJpaEntity
import org.rnair.driveplusplus.userservice.infrastructure.mappers.InstructorProfileMapper
import java.util.UUID

@ApplicationScoped
class PanacheInstructorProfileRepository :
    InstructorProfileRepository,
    PanacheRepositoryBase<InstructorProfileJpaEntity, UUID> {
    override fun save(profile: InstructorProfile): InstructorProfile {
        val entity = InstructorProfileMapper.toEntity(profile)
        val managed =
            if (findById(entity.userId) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return InstructorProfileMapper.toDomain(managed)
    }

    override fun findByUserId(id: UserId) = findById(id.value)?.let(InstructorProfileMapper::toDomain)

    override fun findViewByUserId(id: UserId) =
        getEntityManager()
            .createQuery("$VIEW_SELECT where p.userId = :id", Array<Any>::class.java)
            .setParameter("id", id.value)
            .resultList
            .firstOrNull()
            ?.let(::toView)

    override fun findAll(page: PageRequest): PageResult<InstructorView> {
        val items =
            getEntityManager()
                .createQuery("$VIEW_SELECT order by p.lastName, p.firstName, p.userId", Array<Any>::class.java)
                .setFirstResult(page.page * page.size)
                .setMaxResults(page.size)
                .resultList
                .map(::toView)
        return PageResult(items, page.page, page.size, count())
    }

    private fun toView(row: Array<Any>) =
        InstructorView(
            InstructorProfileMapper.toDomain(row[0] as InstructorProfileJpaEntity),
            row[1] as String,
            row[2] as AccountStatus,
        )

    private companion object {
        const val VIEW_SELECT =
            "select p, a.email, a.status from InstructorProfileJpaEntity p join UserAccountJpaEntity a on a.id = p.userId"
    }
}
