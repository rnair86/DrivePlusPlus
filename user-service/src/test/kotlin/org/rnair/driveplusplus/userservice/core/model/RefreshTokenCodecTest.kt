package org.rnair.driveplusplus.userservice.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class RefreshTokenCodecTest {
    @Test
    fun generates32ByteBase64UrlTokenWithoutPadding() {
        val token = RefreshTokenCodec.generateRawToken()

        assertTrue(token.matches(Regex("^[A-Za-z0-9_-]{43}$")), "unexpected token format: length=${token.length}")
        assertEquals(32, Base64.getUrlDecoder().decode(token).size)
    }

    @Test
    fun generatesDistinctTokensAcrossCalls() {
        val first = RefreshTokenCodec.generateRawToken()
        val second = RefreshTokenCodec.generateRawToken()

        assertNotEquals(first, second)
    }

    @Test
    fun hashesTokenToLowercase64CharSha256Hex() {
        val hash = RefreshTokenCodec.sha256Hex("test-token")

        assertEquals("4c5dc9b7708905f77f5e5d16316b5dfb425e68cb326dcd55a860e90a7707031e", hash)
        assertEquals(64, hash.length)
        assertEquals(hash, RefreshTokenCodec.sha256Hex("test-token"))
        assertNotEquals(hash, RefreshTokenCodec.sha256Hex("other-token"))
    }
}
