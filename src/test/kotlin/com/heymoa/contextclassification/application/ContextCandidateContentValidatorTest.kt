package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.text.Normalizer

class ContextCandidateContentValidatorTest {
    private val validator = ContextCandidateContentValidator()

    @Test
    fun `AI golden과 같은 바이트를 같은 token 수로 세고 512 경계를 강제한다`() {
        val fixture = ObjectMapper(YAMLFactory()).readTree(
            requireNotNull(javaClass.getResourceAsStream("/contracts/app453-tokenizer-golden.yml")),
        )
        assertThat(fixture["tokenizerVersion"].textValue()).isEqualTo("tiktoken:0.13.0:o200k_base")
        val encoding = Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.O200K_BASE)

        fixture["cases"].forEach { case ->
            val content = case["content"].textValue()
            assertThat(Normalizer.normalize(content, Normalizer.Form.NFC)).isEqualTo(content)
            assertThat(content.codePointCount(0, content.length)).isEqualTo(case["codePoints"].intValue())
            assertThat(sha256(content)).isEqualTo(case["sha256"].textValue())
            assertThat(encoding.countTokens(content)).isEqualTo(case["expectedTokens"].intValue())
            if (case["invariantVerdict"].textValue() == "ACCEPT") {
                assertThatCode { validator(content) }.doesNotThrowAnyException()
            } else {
                assertThatThrownBy { validator(content) }
                    .isInstanceOf(ContextApplyInvalidException::class.java)
            }
        }
    }

    @Test
    fun `저장할 content를 NFC로 정규화한다`() {
        assertThat(validator("e\u0301 결정")).isEqualTo("é 결정")
    }

    @Test
    fun `NFC 외의 앞뒤 공백과 줄바꿈은 content로 보존한다`() {
        assertThat(validator(" 결정\n")).isEqualTo(" 결정\n")
    }

    private fun sha256(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
