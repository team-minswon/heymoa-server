package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.assertj.core.api.Assertions.assertThat
import java.nio.file.Path
import kotlin.io.path.readText

class AsyncApiContract private constructor(private val root: JsonNode) {
    private val objectMapper = ObjectMapper()

    fun messageExample(messageName: String): JsonNode = message(messageName)
        .path("examples")
        .path(0)
        .path("payload")
        .also { assertThat(it.isMissingNode).isFalse() }

    fun assertJsonMessage(messageName: String, payload: String) {
        val actual = objectMapper.readTree(payload)
        val schema = message(messageName).path("payload")
        assertThat(actual.isObject).isTrue()
        val properties = schema.path("properties")
        val required = schema.path("required").map { it.asText() }.toSet()
        required.forEach { assertThat(actual.has(it)).describedAs("required field %s", it).isTrue() }
        if (schema.path("additionalProperties").isBoolean && !schema.path("additionalProperties").asBoolean()) {
            actual.fieldNames().forEachRemaining { field ->
                assertThat(properties.has(field)).describedAs("unknown field %s", field).isTrue()
            }
        }
        actual.fields().forEachRemaining { (field, value) -> validateValue(field, value, properties.path(field)) }
    }

    /**
     * binary message의 크기 제약을 **계약에서 읽어** 검사한다.
     *
     * 상한을 인자로 받던 시절에는 DocsTest가 넘긴 리터럴과 `asyncapi.yml`의 `maxLength`가 갈려도
     * 아무것도 깨지지 않았다. 같은 숫자가 두 곳에 있으면 반드시 갈린다.
     */
    fun assertBinaryFrame(messageName: String, frame: ByteArray) {
        val payload = message(messageName).path("payload")
        val minLength = payload.path("minLength").also {
            assertThat(it.isIntegralNumber).describedAs("%s minLength", messageName).isTrue()
        }.asInt()
        val maxLength = payload.path("maxLength").also {
            assertThat(it.isIntegralNumber).describedAs("%s maxLength", messageName).isTrue()
        }.asInt()

        require(frame.size >= minLength) { "$messageName frame은 ${minLength}byte 이상이어야 합니다." }
        require(frame.size % PCM_SAMPLE_BYTES == 0) { "$messageName frame은 짝수 byte여야 합니다." }
        require(frame.size <= maxLength) { "$messageName frame이 최대 크기를 초과했습니다." }
    }

    /** 계약이 선언한 binary 상한. 런타임 상한과 대조하는 쪽에서 쓴다. */
    fun binaryMaxLength(messageName: String): Int = message(messageName).path("payload").path("maxLength").asInt()

    fun assertChannelAddress(channelName: String, expected: String) {
        assertThat(root.at("/channels/$channelName/address").asText()).isEqualTo(expected)
    }

    private fun validateValue(field: String, value: JsonNode, schema: JsonNode) {
        if (value.isNull) {
            assertThat(schema.path("nullable").asBoolean()).describedAs("nullable field %s", field).isTrue()
            return
        }
        when (schema.path("type").asText()) {
            "string" -> assertThat(value.isTextual).describedAs(field).isTrue()
            "integer" -> assertThat(value.isIntegralNumber).describedAs(field).isTrue()
            "number" -> assertThat(value.isNumber).describedAs(field).isTrue()
            "object" -> assertThat(value.isObject).describedAs(field).isTrue()
            "boolean" -> assertThat(value.isBoolean).describedAs(field).isTrue()
        }
        if (schema.path("enum").isArray) {
            assertThat(schema.path("enum").map { it.asText() }).contains(value.asText())
        }
        schema.path("pattern").takeIf { it.isTextual }?.let {
            assertThat(value.asText()).matches(it.asText())
        }
        schema.path("minimum").takeIf { it.isNumber }?.let {
            assertThat(value.asDouble()).isGreaterThanOrEqualTo(it.asDouble())
        }
    }

    private fun message(messageName: String): JsonNode = root.at("/components/messages/$messageName")
        .also { assertThat(it.isMissingNode).describedAs("message %s", messageName).isFalse() }

    companion object {
        /** PCM16 한 샘플의 byte 수. 짝수 제약의 근거다. */
        const val PCM_SAMPLE_BYTES = 2

        fun load(path: Path = Path.of("asyncapi.yml")): AsyncApiContract = AsyncApiContract(
            ObjectMapper(YAMLFactory()).registerKotlinModule().readTree(path.readText()),
        )
    }
}
