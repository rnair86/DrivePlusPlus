package org.rnair.driveplusplus.userservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import org.rnair.driveplusplus.userservice.infrastructure.entities.UserAccountJpaEntity
import org.rnair.driveplusplus.userservice.infrastructure.mappers.UserAccountMapper
import java.util.UUID

@ApplicationScoped
class PanacheUserAccountRepository :
    UserAccountRepository,
    PanacheRepositoryBase<UserAccountJpaEntity, UUID> {
    override fun save(account: UserAccount): UserAccount {
        val e = UserAccountMapper.toEntity(account)
        persist(e)
        return UserAccountMapper.toDomain(e)
    }

    override fun findById(id: UserId) = findById(id.value)?.let(UserAccountMapper::toDomain)

    override fun findByIdForUpdate(id: UserId): UserAccount? {
        val em = getEntityManager()
        val entity = em.find(UserAccountJpaEntity::class.java, id.value, LockModeType.PESSIMISTIC_WRITE) ?: return null
        // Refresh so an earlier unlocked read (e.g. findByEmail before bcrypt) cannot return a stale status from L1.
        em.refresh(entity, LockModeType.PESSIMISTIC_WRITE)
        return UserAccountMapper.toDomain(entity)
    }

    override fun findByEmail(email: String) =
        find("email", email)
            .firstResult()
            ?.let(UserAccountMapper::toDomain)

    override fun existsByEmail(email: String) = count("email", email) > 0

    override fun updateStatus(
        id: UserId,
        status: AccountStatus,
    ) {
        update("status = ?1 where id = ?2", status, id.value)
    }

    override fun getCount(): Long = count()

    override fun acquireBootstrapLock() {
        // Released automatically when the transaction commits or rolls back
        getEntityManager()
            .createNativeQuery("select pg_advisory_xact_lock(?1)")
            .setParameter(1, BOOTSTRAP_LOCK_KEY)
            .resultList
    }

    internal companion object {
        const val BOOTSTRAP_LOCK_KEY = 4_815_162_342L
    }
}
