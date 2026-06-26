package com.realillust.apikey.domain

import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.Base64

data class GeneratedApiSecret(
    val value: String,
    val suffix: String,
)

@Component
class ApiSecretGenerator {
    private val secureRandom = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun generate(): GeneratedApiSecret {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        val value = "sk_live_${encoder.encodeToString(bytes)}"
        return GeneratedApiSecret(
            value = value,
            suffix = value.takeLast(4),
        )
    }
}
