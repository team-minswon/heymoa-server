package com.realillust.inspection.domain

import org.springframework.stereotype.Component
import java.security.SecureRandom

@Component
class InspectionPublicIdGenerator {
    fun generate(): String = "insp_${randomToken()}"

    private fun randomToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString(separator = "") { "%02x".format(it) }
    }

    companion object {
        private const val TOKEN_BYTES = 16
        private val secureRandom = SecureRandom()
    }
}
