package com.realillust.idempotency.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdempotencyFingerprintTest {

    @Test
    fun `같은 메서드 operation body는 같은 지문을 생성한다`() {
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
    fun `다른 원문 body는 다른 지문을 생성한다`() {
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
