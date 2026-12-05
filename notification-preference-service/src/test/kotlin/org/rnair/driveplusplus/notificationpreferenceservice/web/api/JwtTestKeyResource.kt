package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64

class JwtTestKeyResource : QuarkusTestResourceLifecycleManager {
    private var publicKeyPath: Path? = null
    private var privateKeyPath: Path? = null

    override fun start(): Map<String, String> {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pubFile = Files.createTempFile("dpp-jwt-pub-", ".pem")
        val privFile = Files.createTempFile("dpp-jwt-priv-", ".pem")
        Files.writeString(pubFile, toPem("PUBLIC KEY", keyPair.public.encoded))
        Files.writeString(privFile, toPem("PRIVATE KEY", keyPair.private.encoded))
        publicKeyPath = pubFile
        privateKeyPath = privFile
        return mapOf(
            "mp.jwt.verify.publickey.location" to pubFile.toUri().toString(),
            "smallrye.jwt.sign.key.location" to privFile.toUri().toString(),
        )
    }

    override fun stop() {
        publicKeyPath?.let(Files::deleteIfExists)
        privateKeyPath?.let(Files::deleteIfExists)
    }

    private fun toPem(
        type: String,
        encoded: ByteArray,
    ): String {
        val base64 = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(encoded)
        return "-----BEGIN $type-----\n$base64\n-----END $type-----\n"
    }
}
