package com.realillust.idempotency.application

import java.security.MessageDigest

object IdempotencyFingerprint {
    fun create(method: String, operationId: String, body: ByteArray): String {
        val bodyHash = sha256Hex(body)
        val source = "${method.uppercase()}\n$operationId\n$bodyHash"
        return sha256Hex(source.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
