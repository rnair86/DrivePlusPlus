package org.rnair.driveplusplus.userservice.infrastructure.entities

import com.rnair.drivingplusplus.commons.persistence.BaseJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "refresh_tokens")
class RefreshTokenJpaEntity : BaseJpaEntity() {
    @Column(name = "user_id")
    lateinit var userId: UUID

    @Column(name = "family_id")
    lateinit var familyId: UUID

    @Column(name = "token_hash")
    lateinit var tokenHash: String

    @Column(name = "expires_at")
    lateinit var expiresAt: Instant

    @Column(name = "replaced_at")
    var replacedAt: Instant? = null

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null
}
