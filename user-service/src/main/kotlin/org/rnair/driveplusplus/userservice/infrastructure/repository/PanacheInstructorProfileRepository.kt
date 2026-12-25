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
        // Assigns through the entity's setters: merge() of a detached copy missed changed columns under @DynamicUpdate.
        val managed = findById(profile.userId.value)
        val entity = managed ?: InstructorProfileJpaEntity().apply { userId = profile.userId.value }
        InstructorProfileMapper.copyTo(profile, entity)
        if (managed == null) {
            persist(entity)
        } else {
            // Returns what is stored, including columns another transaction changed since the read.
            getEntityManager().flush()
            getEntityManager().refresh(entity)
        }
        return InstructorProfileMapper.toDomain(entity)
    }

    override fun findByUserId(id: UserId) = findById(id.value)?.let(InstructorProfileMapper::toDomain)

    override fun findViewByUserId(id: UserId) =
        getEntityManager()
            .createQuery("$VIEW_SELECT where p.userId = :id", Array<Any>::class.java)
            .setParameter("id", id.value)
            .resultList
            .firstOrNull()
            ?.let(::toView)

    override fun findAll(
        query: String?,
        page: PageRequest,
    ): PageResult<InstructorView> {
        val term = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // locate, not like, so "%" and "_" in a query are matched literally
        val where =
            if (term == null) {
                ""
            } else {
                """
                 where (locate(:term, lower(p.firstName)) > 0
                   or locate(:term, lower(p.lastName)) > 0
                   or locate(:term, lower(concat(p.firstName, ' ', p.lastName))) > 0)
                """
            }
        val items =
            getEntityManager()
                .createQuery("$VIEW_SELECT$where order by p.lastName, p.firstName, p.userId", Array<Any>::class.java)
        val total = getEntityManager().createQuery("select count(p) $VIEW_FROM$where", Long::class.javaObjectType)
        term?.let { value -> listOf(items, total).forEach { it.setParameter("term", value) } }
        return PageResult(
            items
                .setFirstResult(page.page * page.size)
                .setMaxResults(page.size)
                .resultList
                .map(::toView),
            page.page,
            page.size,
            total.singleResult,
        )
    }

    private fun toView(row: Array<Any>) =
        InstructorView(
            InstructorProfileMapper.toDomain(row[0] as InstructorProfileJpaEntity),
            row[1] as String,
            row[2] as AccountStatus,
        )

    private companion object {
        const val VIEW_FROM = "from InstructorProfileJpaEntity p join UserAccountJpaEntity a on a.id = p.userId"
        const val VIEW_SELECT = "select p, a.email, a.status $VIEW_FROM"
    }
}
