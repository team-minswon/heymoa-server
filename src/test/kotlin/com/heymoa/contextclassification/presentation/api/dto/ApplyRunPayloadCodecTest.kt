package com.heymoa.contextclassification.presentation.api.dto

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ApplyRunPayloadCodecTest {
    private val codec = ApplyRunPayloadCodec()

    @Test
    fun `payloadHash를 제외하고 NFC JCS UTF8 SHA256을 계산한다`() {
        val rawJson = """{"schemaVersion":1,"payloadHash":"${"f".repeat(64)}",""" +
            """"drops":[{"rawDelta":{"\u0065\u0301":"Cafe\u0301"}}],""" +
            """"runCompletedAt":"2026-08-21T01:02:03.456Z",""" +
            """"runStartedAt":"2026-08-21T01:02:03.123Z"}"""

        val result = codec.canonicalize(rawJson)

        assertThat(result.canonicalJson).isEqualTo(
            """{"drops":[{"rawDelta":{"é":"Café"}}],"runCompletedAt":"2026-08-21T01:02:03.456Z","runStartedAt":"2026-08-21T01:02:03.123Z","schemaVersion":1}""",
        )
        assertThat(result.canonicalUtf8.toHex()).isEqualTo(
            "7b2264726f7073223a5b7b2272617744656c7461223a7b22c3a9223a22436166c3a9227d7d5d2c2272756e436f6d706c657465644174223a22323032362d30382d32315430313a30323a30332e3435365a222c2272756e537461727465644174223a22323032362d30382d32315430313a30323a30332e3132335a222c22736368656d6156657273696f6e223a317d",
        )
        assertThat(result.sha256).isEqualTo(
            "f4e08e867e829eef2f1d3af96331f82ac3dc32bce0028ead3c6552a96c8f9a60",
        )
    }

    @Test
    fun `원문 중복 key를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"drops":[],"drops":[]}""",
            PayloadHashFailureReason.DUPLICATE_KEY,
        )
    }

    @Test
    fun `NFC 정규화 뒤 충돌하는 key를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"rawDelta":{"\u0065\u0301":1,"é":2}}""",
            PayloadHashFailureReason.NFC_KEY_COLLISION,
        )
    }

    @Test
    fun `non finite number를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"rawDelta":{"value":Infinity}}""",
            PayloadHashFailureReason.NON_FINITE_NUMBER,
        )
    }

    @Test
    fun `JavaScript safe integer 범위 밖 정수를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"rawDelta":{"value":9007199254740993}}""",
            PayloadHashFailureReason.NON_JCS_NUMBER,
        )
    }

    @Test
    fun `UTC millisecond가 아닌 timestamp를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"runStartedAt":"2026-08-21T01:02:03.1234Z"}""",
            PayloadHashFailureReason.INVALID_TIMESTAMP,
        )
    }

    @Test
    fun `유효한 형식처럼 보여도 존재하지 않는 timestamp를 거절한다`() {
        assertReason(
            """{"schemaVersion":1,"runStartedAt":"2026-13-21T01:02:03.123Z"}""",
            PayloadHashFailureReason.INVALID_TIMESTAMP,
        )
    }

    @Test
    fun `첫 JSON object 뒤에 trailing token이 있으면 거절한다`() {
        assertThatThrownBy { codec.canonicalize("""{"schemaVersion":1} true""") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun assertReason(rawJson: String, reason: PayloadHashFailureReason) {
        assertThatThrownBy { codec.canonicalize(rawJson) }
            .isInstanceOfSatisfying(PayloadHashException::class.java) {
                assertThat(it.reason).isEqualTo(reason)
            }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
