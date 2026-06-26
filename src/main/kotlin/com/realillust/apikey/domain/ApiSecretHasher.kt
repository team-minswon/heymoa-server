package com.realillust.apikey.domain

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class ApiSecretHasher(
    @Value("\${realillust.api-key.hash-pepper:test-api-key-pepper}") private val pepper: String,
) {
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun hash(secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pepper.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return encoder.encodeToString(mac.doFinal(secret.toByteArray(Charsets.UTF_8)))
    }
}
