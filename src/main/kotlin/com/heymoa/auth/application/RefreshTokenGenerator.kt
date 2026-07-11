package com.heymoa.auth.application

import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class RefreshTokenGenerator(private val authProperties: AuthProperties) {

    private val secureRandom = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun generate(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    fun hash(rawToken: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        val key = SecretKeySpec(
            authProperties.refreshToken.hashSecret.toByteArray(Charsets.UTF_8),
            HMAC_ALGORITHM,
        )
        mac.init(key)
        val digest = mac.doFinal(rawToken.toByteArray(Charsets.UTF_8))

        return digest.joinToString(separator = "") { "%02x".format(it) }
    }

    companion object {
        private const val TOKEN_BYTES = 32
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
