package com.realillust.idempotency.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdempotencyFingerprintTest {

    @Test
    fun `same method route and body produce same fingerprint`() {
        val first = IdempotencyFingerprint.create(
            method = "POST",
            operationId = "analysis.create",
            body = """{"input":{"kind":"test"}}""".toByteArray(),
        )
        val second = IdempotencyFingerprint.create(
            method = "post",
            operationId = "analysis.create",
            body = """{"input":{"kind":"test"}}""".toByteArray(),
        )

        assertThat(first).isEqualTo(second)
        assertThat(first).hasSize(64)
    }

    @Test
    fun `different raw body produces different fingerprint`() {
        val first = IdempotencyFingerprint.create(
            method = "POST",
            operationId = "analysis.create",
            body = """{"input":{"kind":"a"}}""".toByteArray(),
        )
        val second = IdempotencyFingerprint.create(
            method = "POST",
            operationId = "analysis.create",
            body = """{"input":{"kind":"b"}}""".toByteArray(),
        )

        assertThat(first).isNotEqualTo(second)
    }
}
