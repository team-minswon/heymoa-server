package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AiPayloadHashFixtureContractTest {
    private val codec = ApplyRunPayloadCodec()
    private val fixture = ObjectMapper(YAMLFactory()).readTree(
        checkNotNull(javaClass.getResourceAsStream("/contracts/payload-hash-v1.yml")),
    )

    @Test
    fun `AI fixture의 valid golden을 Kotlin codec과 byte 단위로 공유한다`() {
        assertThat(fixture["schemaVersion"].intValue()).isEqualTo(1)
        assertThat(fixture["algorithm"].textValue()).isEqualTo("SHA-256")
        assertThat(fixture["canonicalization"].textValue()).isEqualTo("RFC-8785-JCS")
        assertThat(fixture["unicodeNormalization"].textValue()).isEqualTo("NFC")
        assertThat(fixture["excludedFields"].map { it.textValue() }).containsExactly("payloadHash")
        assertThat(fixture["timestampFormat"].textValue()).isEqualTo("UTC-millisecond")
        fixture["valid"].forEach { vector ->
            val result = codec.canonicalize(vector["sourceJson"].textValue())
            assertThat(result.canonicalJson).describedAs(vector["id"].textValue())
                .isEqualTo(vector["canonicalJson"].textValue())
            assertThat(result.canonicalUtf8.toHex()).describedAs(vector["id"].textValue())
                .isEqualTo(vector["canonicalUtf8Hex"].textValue())
            assertThat(result.sha256).describedAs(vector["id"].textValue())
                .isEqualTo(vector["sha256"].textValue())
        }
    }

    @Test
    fun `AI fixture의 invalid reason을 모두 같은 이유로 거절한다`() {
        fixture["invalid"].forEach { vector ->
            assertThatThrownBy { codec.canonicalize(vector["sourceJson"].textValue()) }
                .isInstanceOfSatisfying(PayloadHashException::class.java) {
                    assertThat(it.reason.name).isEqualTo(vector["reason"].textValue())
                }
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
