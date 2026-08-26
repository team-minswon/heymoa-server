package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ApplyRunRequestTest {
    private val objectMapper = jacksonObjectMapper()

    @Test
    fun `nested object의 추가 필드를 거절한다`() {
        val raw = validJson().replace(
            "\"renderedTextHash\":\"${"a".repeat(64)}\"",
            "\"renderedTextHash\":\"${"a".repeat(64)}\",\"unexpected\":1",
        )

        assertThatThrownBy { request(raw) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `Int 범위를 넘는 정수를 조용히 축소하지 않는다`() {
        val raw = validJson().replace("\"rawDeltaCount\":0", "\"rawDeltaCount\":4294967296")

        assertThatThrownBy { request(raw) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `contextFromSequence 명시 null과 legacy 생략을 구분한다`() {
        val explicitNull = request(validJson())
        val omitted = request(validJson().replace("\"contextFromSequence\":null,", ""))

        assertThat(explicitNull.contextFromSequence).isNull()
        assertThat(explicitNull.contextFromSequenceOmitted).isFalse()
        assertThat(omitted.contextFromSequence).isNull()
        assertThat(omitted.contextFromSequenceOmitted).isTrue()
    }

    @Test
    fun `contextFromSequence 정수를 보존한다`() {
        val command = request(validJson().replace("\"contextFromSequence\":null", "\"contextFromSequence\":10"))

        assertThat(command.contextFromSequence).isEqualTo(10)
        assertThat(command.contextFromSequenceOmitted).isFalse()
    }

    @Test
    fun `contextFromSequence의 문자열과 소수를 거절한다`() {
        assertThatThrownBy {
            request(validJson().replace("\"contextFromSequence\":null", "\"contextFromSequence\":\"10\""))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            request(validJson().replace("\"contextFromSequence\":null", "\"contextFromSequence\":1.5"))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun request(raw: String) = ApplyRunRequest(objectMapper.readTree(raw)).toCommand(
        "0HZX2K7M9Q4AB",
        "run-key",
        "c".repeat(64),
    )

    private fun validJson() = """{"schemaVersion":1,"snapshotKey":"${"b".repeat(
        64,
    )}","payloadHash":"${"c".repeat(
        64,
    )}","fromSequence":1,"toSequence":1,"contextFromSequence":null,"modelVersion":"model","promptVersion":"prompt","tokenizerVersion":"tokenizer","shortlistVersion":"shortlist","renderedLineMap":[{"line":1,"source":"BATCH","segmentId":"0HZX2K7M9Q4AC","sequence":1,"startOffset":0,"endOffset":1,"renderedTextHash":"${"a".repeat(
        64,
    )}"}],"shortlist":[],"rawDeltaCount":0,"semanticUnitCount":0,"deltas":[],"drops":[],"partialInvalid":false,"rawDeltaSaturated":false,"semanticUnitSaturated":false,"runStartedAt":"2026-08-21T01:02:03.123Z","runCompletedAt":"2026-08-21T01:02:03.456Z"}"""
}
