package com.heymoa.contextclassification.application

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.time.Instant

class OutboxDecodeException(message: String) : RuntimeException(message)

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

    fun exact(node: JsonNode, fields: Set<String>) {
        if (!node.isObject || node.fieldNames().asSequence().toSet() != fields) {
            fail("outbox payload field가 올바르지 않습니다")
        }
    }

    fun required(node: JsonNode, field: String): JsonNode = node.get(field)?.takeUnless { it.isNull }
        ?: fail("outbox payload field가 없습니다")

    fun nullable(node: JsonNode, field: String): JsonNode {
        if (!node.has(field)) fail("outbox payload nullable field가 없습니다")
        return node.get(field)
    }

    fun text(node: JsonNode, field: String): String = required(node, field).takeIf { it.isTextual }?.textValue()
        ?: fail("outbox payload 문자열 field가 올바르지 않습니다")

    fun tsid(node: JsonNode, field: String): String = text(node, field).takeIf(TSID_PATTERN::matches)
        ?: fail("outbox payload TSID field가 올바르지 않습니다")

    fun runKey(node: JsonNode, field: String): String = text(node, field).takeIf(RUN_KEY_PATTERN::matches)
        ?: fail("outbox payload runKey field가 올바르지 않습니다")

    fun long(node: JsonNode, field: String): Long {
        val value = required(node, field)
        if (!value.isIntegralNumber || !value.canConvertToLong()) fail("outbox payload 숫자 field가 올바르지 않습니다")
        return value.longValue()
    }

    fun int(node: JsonNode, field: String): Int {
        val value = required(node, field)
        if (!value.isIntegralNumber || !value.canConvertToInt()) fail("outbox payload 정수 field가 올바르지 않습니다")
        return value.intValue()
    }

    fun bool(node: JsonNode, field: String): Boolean = required(node, field).takeIf { it.isBoolean }?.booleanValue()
        ?: fail("outbox payload boolean field가 올바르지 않습니다")

    fun instant(node: JsonNode, field: String): Instant = try {
        Instant.parse(text(node, field))
    } catch (_: Exception) {
        fail("outbox payload 시각 field가 올바르지 않습니다")
    }

    inline fun <reified T : Enum<T>> enum(node: JsonNode, field: String): T = try {
        enumValueOf(text(node, field))
    } catch (_: Exception) {
        fail("outbox payload enum field가 올바르지 않습니다")
    }

    inline fun <reified T : Enum<T>> nullableEnum(node: JsonNode, field: String): T? =
        nullable(node, field).takeUnless { it.isNull }?.let { value ->
            if (!value.isTextual) fail("outbox payload nullable enum field가 올바르지 않습니다")
            try {
                enumValueOf<T>(value.textValue())
            } catch (_: Exception) {
                fail("outbox payload nullable enum field가 올바르지 않습니다")
            }
        }

    fun fail(message: String): Nothing = throw OutboxDecodeException(message)

    companion object {
        val TSID_PATTERN = Regex("^[0-9A-HJKMNP-TV-Z]{13}$")
        val RUN_KEY_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")
        val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}
