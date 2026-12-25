package org.rnair.driveplusplus.userservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.infrastructure.entities.StudentProfileJpaEntity
import org.rnair.driveplusplus.userservice.infrastructure.mappers.StudentProfileMapper
import java.util.UUID

@ApplicationScoped
class PanacheStudentProfileRepository :
    StudentProfileRepository,
    PanacheRepositoryBase<StudentProfileJpaEntity, UUID> {
    override fun save(profile: StudentProfile): StudentProfile {
        val entity = StudentProfileMapper.toEntity(profile)
        val managed =
            if (findById(entity.userId) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return StudentProfileMapper.toDomain(managed)
    }

    override fun findByUserId(id: UserId) = findById(id.value)?.let(StudentProfileMapper::toDomain)

    override fun findViewByUserId(id: UserId) =
        getEntityManager()
            .createQuery("$VIEW_SELECT where p.userId = :id", Array<Any>::class.java)
            .setParameter("id", id.value)
            .resultList
            .firstOrNull()
            ?.let(::toView)

    override fun findViewByUserIdForUpdate(id: UserId): StudentView? {
        // SELECT ... FOR UPDATE; the view query then returns this same locked entity.
        findById(id.value, LockModeType.PESSIMISTIC_WRITE) ?: return null
        return findViewByUserId(id)
    }

    override fun search(
        query: String?,
        page: PageRequest,
    ): PageResult<StudentView> {
        val term = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // locate, not like, so "%" and "_" in a query are matched literally
        val where =
            if (term == null) {
                ""
            } else {
                """
                 and (locate(:term, lower(a.email)) > 0
                   or locate(:term, lower(p.firstName)) > 0
                   or locate(:term, lower(p.lastName)) > 0
                   or locate(:term, lower(concat(p.firstName, ' ', p.lastName))) > 0)
                """
            }
        val items =
            getEntityManager()
                .createQuery("$VIEW_SELECT where a.role = :role$where order by p.lastName, p.firstName, p.userId", Array<Any>::class.java)
        val total = getEntityManager().createQuery("select count(p) $VIEW_FROM where a.role = :role$where", Long::class.javaObjectType)
        listOf(items, total).forEach { q ->
            q.setParameter("role", UserRole.STUDENT)
            term?.let { q.setParameter("term", it) }
        }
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
        StudentView(
            StudentProfileMapper.toDomain(row[0] as StudentProfileJpaEntity),
            row[1] as String,
            row[2] as AccountStatus,
        )

    private companion object {
        const val VIEW_FROM = "from StudentProfileJpaEntity p join UserAccountJpaEntity a on a.id = p.userId"
        const val VIEW_SELECT = "select p, a.email, a.status $VIEW_FROM"
    }
}
