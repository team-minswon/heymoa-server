package com.realillust.webhook.application

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object WebhookSigner {
    fun sign(secret: String, timestamp: Long, payload: String): String {
        val message = "$timestamp.$payload"
        val signingKey = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(signingKey)
        }
        val rawHmac = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return "v1=" + rawHmac.joinToString("") { "%02x".format(it) }
    }
}
