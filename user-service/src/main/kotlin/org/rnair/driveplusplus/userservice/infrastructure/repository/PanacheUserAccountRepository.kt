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

    override fun findByIdForUpdate(id: UserId) =
        find("id", id.value)
            .withLock(LockModeType.PESSIMISTIC_WRITE)
            .firstResult()
            ?.let(UserAccountMapper::toDomain)

    override fun findByEmail(email: String) =
        find("email", email)
            .firstResult()
            ?.let(UserAccountMapper::toDomain)

    override fun findByEmailForUpdate(email: String) =
        find("email", email)
            .withLock(LockModeType.PESSIMISTIC_WRITE)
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
