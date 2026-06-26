package com.realillust.apikey.domain

import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.Base64

@Component
class ApiKeyIdGenerator {
    private val secureRandom = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun generate(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return "key_${encoder.encodeToString(bytes)}"
    }
}
