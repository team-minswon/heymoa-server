package com.realillust.analysis.application

import tools.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdempotencyHasherTest {
    private val objectMapper = ObjectMapper()

    @Test
    fun `객체의 필드 순서가 달라도 동일한 해시를 생성한다`() {
        val payload1 = objectMapper.readTree("""{"a": 1, "b": {"y": 2, "x": 1}}""")
        val payload2 = objectMapper.readTree("""{"b": {"x": 1, "y": 2}, "a": 1}""")

        val hash1 = IdempotencyHasher.hash(payload1)
        val hash2 = IdempotencyHasher.hash(payload2)

        assertThat(hash1).isEqualTo(hash2)
        assertThat(hash1.length).isEqualTo(64) // SHA-256 hex length
    }
}
