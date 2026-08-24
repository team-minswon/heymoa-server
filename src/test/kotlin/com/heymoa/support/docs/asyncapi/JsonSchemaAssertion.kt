package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

internal class JsonSchemaAssertion(private val root: JsonNode) {
    fun assertMatches(actual: JsonNode, schema: JsonNode) {
        validate(actual, schema, "$")
    }

    private fun validate(actual: JsonNode, originalSchema: JsonNode, path: String) {
        val schema = resolve(originalSchema)
        validateEnumAndConst(actual, schema, path)
        if (actual.isNull) {
            requireSchema(schema.path("nullable").asBoolean()) { "$path is not nullable" }
            return
        }

        validateType(actual, schema, path)
        validateScalar(actual, schema, path)
        if (actual.isObject) validateObject(actual, schema, path)
        if (actual.isArray) validateArray(actual, schema, path)
        validateOneOf(actual, schema, path)
    }

    private fun validateObject(actual: JsonNode, schema: JsonNode, path: String) {
        val properties = schema.path("properties")
        schema.path("required").takeIf(JsonNode::isArray)?.forEach { required ->
            val field = required.asText()
            requireSchema(actual.has(field)) { "$path.$field is required" }
        }
        if (schema.path("additionalProperties").isBoolean && !schema.path("additionalProperties").asBoolean()) {
            actual.fieldNames().forEachRemaining { field ->
                requireSchema(properties.has(field)) { "$path.$field is not allowed" }
            }
        }
        actual.properties().forEach { (field, value) ->
            properties.path(field).takeUnless(JsonNode::isMissingNode)?.let { propertySchema ->
                validate(value, propertySchema, "$path.$field")
            }
        }
    }

    private fun validateArray(actual: JsonNode, schema: JsonNode, path: String) {
        schema.path("minItems").takeIf(JsonNode::isIntegralNumber)?.let {
            requireSchema(actual.size() >= it.intValue()) { "$path has fewer than ${it.intValue()} items" }
        }
        schema.path("maxItems").takeIf(JsonNode::isIntegralNumber)?.let {
            requireSchema(actual.size() <= it.intValue()) { "$path has more than ${it.intValue()} items" }
        }
        schema.path("items").takeUnless(JsonNode::isMissingNode)?.let { itemSchema ->
            actual.forEachIndexed { index, item -> validate(item, itemSchema, "$path[$index]") }
        }
    }

    private fun validateOneOf(actual: JsonNode, schema: JsonNode, path: String) {
        val branches = schema.path("oneOf").takeIf(JsonNode::isArray) ?: return
        val matches = branches.count { branch -> runCatching { validate(actual, branch, path) }.isSuccess }
        requireSchema(matches == 1) { "$path must match exactly one oneOf branch, matched $matches" }
    }

    private fun validateEnumAndConst(actual: JsonNode, schema: JsonNode, path: String) {
        schema.path("const").takeUnless(JsonNode::isMissingNode)?.let {
            requireSchema(actual == it) { "$path does not match const" }
        }
        schema.path("enum").takeIf(JsonNode::isArray)?.let { values ->
            requireSchema(values.any { it == actual }) { "$path is not in enum" }
        }
    }

    private fun validateType(actual: JsonNode, schema: JsonNode, path: String) {
        val valid = when (schema.path("type").asText()) {
            "string" -> actual.isTextual
            "integer" -> actual.isIntegralNumber
            "number" -> actual.isNumber
            "object" -> actual.isObject
            "array" -> actual.isArray
            "boolean" -> actual.isBoolean
            "" -> true
            else -> false
        }
        requireSchema(valid) { "$path has wrong type" }
    }

    private fun validateScalar(actual: JsonNode, schema: JsonNode, path: String) {
        if (actual.isTextual) {
            val value = actual.textValue()
            val codePoints = value.codePointCount(0, value.length)
            schema.path("minLength").takeIf(JsonNode::isIntegralNumber)?.let {
                requireSchema(codePoints >= it.intValue()) { "$path is shorter than ${it.intValue()}" }
            }
            schema.path("maxLength").takeIf(JsonNode::isIntegralNumber)?.let {
                requireSchema(codePoints <= it.intValue()) { "$path is longer than ${it.intValue()}" }
            }
            schema.path("pattern").takeIf(JsonNode::isTextual)?.let {
                requireSchema(Regex(it.textValue()).matches(value)) { "$path does not match pattern" }
            }
            when (schema.path("format").asText()) {
                "date-time" -> requireSchema(runCatching { OffsetDateTime.parse(value) }.isSuccess) {
                    "$path is not a date-time"
                }

                "uuid" -> requireSchema(runCatching { UUID.fromString(value) }.isSuccess) { "$path is not a UUID" }
            }
        }
        if (actual.isNumber) {
            val value = actual.decimalValue()
            validateBound(value, schema, "minimum", path) { it >= 0 }
            validateBound(value, schema, "maximum", path) { it <= 0 }
        }
    }

    private fun validateBound(
        actual: BigDecimal,
        schema: JsonNode,
        name: String,
        path: String,
        predicate: (Int) -> Boolean,
    ) {
        schema.path(name).takeIf(JsonNode::isNumber)?.let { bound ->
            requireSchema(predicate(actual.compareTo(bound.decimalValue()))) { "$path violates $name" }
        }
    }

    private fun resolve(schema: JsonNode): JsonNode {
        val reference = schema.path("\$ref").takeIf(JsonNode::isTextual)?.textValue() ?: return schema
        requireSchema(reference.startsWith("#/")) { "external ref is not supported: $reference" }
        return root.at(reference.removePrefix("#")).also {
            requireSchema(!it.isMissingNode) { "unresolved ref: $reference" }
        }
    }

    private fun requireSchema(condition: Boolean, message: () -> String) {
        if (!condition) throw AssertionError(message())
    }
}
