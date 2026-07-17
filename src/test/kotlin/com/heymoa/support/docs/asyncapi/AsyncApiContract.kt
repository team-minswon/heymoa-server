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

    fun assertBinaryFrame(frame: ByteArray, maxBytes: Int) {
        require(frame.isNotEmpty()) { "PCM frame은 비어 있을 수 없습니다." }
        require(frame.size % 2 == 0) { "PCM frame은 짝수 byte여야 합니다." }
        require(frame.size <= maxBytes) { "PCM frame이 최대 크기를 초과했습니다." }
    }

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
        fun load(path: Path = Path.of("asyncapi.yml")): AsyncApiContract = AsyncApiContract(
            ObjectMapper(YAMLFactory()).registerKotlinModule().readTree(path.readText()),
        )
    }
}
