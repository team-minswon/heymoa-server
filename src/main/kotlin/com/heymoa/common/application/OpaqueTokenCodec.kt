package com.heymoa.common.application

import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class OpaqueTokenCodec {
    private val secureRandom = SecureRandom()

    fun issue(hashSecret: String): IssuedOpaqueToken {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        val rawValue = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return IssuedOpaqueToken(rawValue = rawValue, digest = digest(rawValue, hashSecret))
    }

    fun digest(rawValue: String, hashSecret: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(hashSecret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        return mac.doFinal(rawValue.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val TOKEN_BYTES = 32
        const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
