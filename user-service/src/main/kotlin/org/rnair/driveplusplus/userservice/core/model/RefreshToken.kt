package org.rnair.driveplusplus.userservice.core.model

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

data class RefreshToken(
    val id: UUID,
    val userId: UserId,
    val familyId: UUID,
    val tokenHash: String,
    val expiresAt: Instant,
    val replacedAt: Instant? = null,
    val revokedAt: Instant? = null,
)

object RefreshTokenCodec {
    private const val TOKEN_BYTE_LENGTH = 32
    private val secureRandom = SecureRandom()
    private val base64UrlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val hexFormat = HexFormat.of()

    fun generateRawToken(): String {
        val bytes = ByteArray(TOKEN_BYTE_LENGTH)
        secureRandom.nextBytes(bytes)
        return base64UrlEncoder.encodeToString(bytes)
    }

    fun sha256Hex(rawToken: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(rawToken.toByteArray(Charsets.UTF_8))
        return hexFormat.formatHex(digest)
    }
}
