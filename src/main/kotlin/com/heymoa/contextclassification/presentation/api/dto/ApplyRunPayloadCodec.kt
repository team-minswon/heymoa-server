package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.core.json.JsonReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.common.domain.BaseException
import org.erdtman.jcs.JsonCanonicalizer
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.format.DateTimeParseException

enum class PayloadHashFailureReason {
    DUPLICATE_KEY,
    NFC_KEY_COLLISION,
    NON_FINITE_NUMBER,
    NON_JCS_NUMBER,
    INVALID_TIMESTAMP,
}

class PayloadHashException(val reason: PayloadHashFailureReason) : BaseException(reason.name)

data class CanonicalPayload(val canonicalJson: String, val canonicalUtf8: ByteArray, val sha256: String)

@Component
class ApplyRunPayloadCodec {
    private val objectMapper = ObjectMapper(
        JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build(),
    ).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun canonicalize(rawJson: String): CanonicalPayload {
        val parsed = try {
            objectMapper.readTree(rawJson)
        } catch (exception: JsonProcessingException) {
            if (exception.message?.contains("Duplicate field") == true) {
                throw PayloadHashException(PayloadHashFailureReason.DUPLICATE_KEY)
            }
            throw IllegalArgumentException("apply payload JSON이 올바르지 않습니다.", exception)
        }
        require(parsed is ObjectNode) { "apply payload는 JSON object여야 합니다." }
        validateTimestamps(parsed)
        val normalized = normalize(parsed) as ObjectNode
        normalized.remove("payloadHash")
        val canonicalUtf8 = JsonCanonicalizer(objectMapper.writeValueAsString(normalized)).encodedUTF8
        return CanonicalPayload(
            canonicalJson = canonicalUtf8.toString(Charsets.UTF_8),
            canonicalUtf8 = canonicalUtf8,
            sha256 = MessageDigest.getInstance("SHA-256")
                .digest(canonicalUtf8)
                .joinToString("") { "%02x".format(it) },
        )
    }

    private fun normalize(node: JsonNode): JsonNode = when {
        node.isObject -> normalizeObject(node as ObjectNode)

        node.isArray -> objectMapper.createArrayNode().also { target ->
            (node as ArrayNode).forEach { target.add(normalize(it)) }
        }

        node.isTextual -> objectMapper.nodeFactory.textNode(Normalizer.normalize(node.textValue(), Normalizer.Form.NFC))

        node.isFloatingPointNumber && !node.doubleValue().isFinite() ->
            throw PayloadHashException(PayloadHashFailureReason.NON_FINITE_NUMBER)

        node.isIntegralNumber && node.bigIntegerValue().abs() > MAX_SAFE_INTEGER ->
            throw PayloadHashException(PayloadHashFailureReason.NON_JCS_NUMBER)

        else -> node.deepCopy()
    }

    private fun normalizeObject(source: ObjectNode): ObjectNode = objectMapper.createObjectNode().also { target ->
        source.properties().forEach { (key, value) ->
            val normalizedKey = Normalizer.normalize(key, Normalizer.Form.NFC)
            if (target.has(normalizedKey)) {
                throw PayloadHashException(PayloadHashFailureReason.NFC_KEY_COLLISION)
            }
            target.set<JsonNode>(normalizedKey, normalize(value))
        }
    }

    private fun validateTimestamps(root: ObjectNode) {
        listOf("runStartedAt", "runCompletedAt").forEach { field ->
            root.get(field)?.let { value ->
                if (!value.isTextual || !UTC_MILLIS.matches(value.textValue()) || !isInstant(value.textValue())) {
                    throw PayloadHashException(PayloadHashFailureReason.INVALID_TIMESTAMP)
                }
            }
        }
    }

    private fun isInstant(value: String): Boolean = try {
        Instant.parse(value)
        true
    } catch (_: DateTimeParseException) {
        false
    }

    companion object {
        private val MAX_SAFE_INTEGER = BigInteger.valueOf(9_007_199_254_740_991L)
        private val UTC_MILLIS = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z$")
    }
}
