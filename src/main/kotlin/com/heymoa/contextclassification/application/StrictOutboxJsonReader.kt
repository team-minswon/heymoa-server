package com.heymoa.contextclassification.application

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.time.Instant

class OutboxDecodeException(message: String) : RuntimeException(message)

/**
 * 저장된 outbox JSON 을 읽는다. **아는 필드만 읽고 모르는 필드는 버린다** — 계약 어휘가 바뀌어도
 * "새 이름으로 쓰고 한동안 둘 다 읽는다"로 끝나고 옛 행이 격리되지 않게 하기 위해서다 (APP-543).
 * 여기서 거절하는 것은 JSON 자체가 깨진 것과 필요한 필드가 없는 것뿐이다. 쓴 쪽과 읽는 쪽이 같은
 * 서버라 값의 불변식은 다시 검사하지 않는다.
 */
class StrictOutboxJsonReader(objectMapper: ObjectMapper) {
    private val mapper = ObjectMapper(
        JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build(),
    ).setConfig(objectMapper.serializationConfig).setConfig(objectMapper.deserializationConfig)

    fun parse(payload: String): JsonNode = try {
        mapper.factory.createParser(payload).use { parser ->
            val node = mapper.readTree<JsonNode>(parser) ?: fail("outbox payload가 비어 있습니다")
            if (parser.nextToken() != null) fail("outbox payload 뒤에 값이 있습니다")
            node
        }
    } catch (exception: OutboxDecodeException) {
        throw exception
    } catch (_: Exception) {
        fail("outbox payload를 해석할 수 없습니다")
    }

    fun required(node: JsonNode, field: String): JsonNode = node.get(field)?.takeUnless { it.isNull }
        ?: fail("outbox payload field가 없습니다: $field")

    fun optional(node: JsonNode, field: String): JsonNode? = node.get(field)?.takeUnless { it.isNull }

    fun text(node: JsonNode, field: String): String = required(node, field).takeIf { it.isTextual }?.textValue()
        ?: fail("outbox payload 문자열 field가 올바르지 않습니다: $field")

    fun optionalText(node: JsonNode, field: String): String? = optional(node, field)?.let {
        it.takeIf { value -> value.isTextual }?.textValue()
            ?: fail("outbox payload 문자열 field가 올바르지 않습니다: $field")
    }

    fun long(node: JsonNode, field: String): Long {
        val value = required(node, field)
        if (!value.isIntegralNumber || !value.canConvertToLong()) {
            fail("outbox payload 숫자 field가 올바르지 않습니다: $field")
        }
        return value.longValue()
    }

    fun int(node: JsonNode, field: String): Int {
        val value = required(node, field)
        if (!value.isIntegralNumber || !value.canConvertToInt()) {
            fail("outbox payload 정수 field가 올바르지 않습니다: $field")
        }
        return value.intValue()
    }

    fun bool(node: JsonNode, field: String): Boolean = required(node, field).takeIf { it.isBoolean }?.booleanValue()
        ?: fail("outbox payload boolean field가 올바르지 않습니다: $field")

    fun instant(node: JsonNode, field: String): Instant = try {
        Instant.parse(text(node, field))
    } catch (_: Exception) {
        fail("outbox payload 시각 field가 올바르지 않습니다: $field")
    }

    fun array(node: JsonNode, field: String): List<JsonNode> {
        val value = optional(node, field) ?: return emptyList()
        if (!value.isArray) fail("outbox payload 배열 field가 올바르지 않습니다: $field")
        return value.toList()
    }

    inline fun <reified T : Enum<T>> enum(node: JsonNode, field: String): T = try {
        enumValueOf(text(node, field))
    } catch (_: Exception) {
        fail("outbox payload enum field가 올바르지 않습니다: $field")
    }

    inline fun <reified T : Enum<T>> optionalEnum(node: JsonNode, field: String): T? =
        optionalText(node, field)?.let { value ->
            try {
                enumValueOf<T>(value)
            } catch (_: Exception) {
                fail("outbox payload enum field가 올바르지 않습니다: $field")
            }
        }

    fun fail(message: String): Nothing = throw OutboxDecodeException(message)
}
