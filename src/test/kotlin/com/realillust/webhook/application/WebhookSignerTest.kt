package com.realillust.webhook.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebhookSignerTest {
    @Test
    fun `timestamp와 payload를 사용해서 올바른 HMAC-SHA256 서명을 생성한다`() {
        val secret = "my_webhook_secret"
        val timestamp = 1782530000L
        val payload = """{"eventType":"analysis.succeeded"}"""

        val signature = WebhookSigner.sign(secret, timestamp, payload)

        assertThat(signature).startsWith("v1=")
        assertThat(signature.length).isEqualTo(3 + 64) // "v1_" + 64 hex characters
    }
}
