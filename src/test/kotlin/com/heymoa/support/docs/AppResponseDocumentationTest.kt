package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

class AppResponseDocumentationTest {
    @Test
    fun `성공 응답은 data 필드를 포함하고 error만 nullable이다`() {
        val fields = AppResponseDocumentation.successResponseFields(
            fieldWithPath("data.userId").description("사용자 ID").docsField(JsonFieldType.STRING),
        )

        assertThat(fields.map { it.path }).containsExactly("success", "data", "error", "data.userId")
        assertThat(fields.single { it.path == "data" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(false)
        assertThat(fields.single { it.path == "error" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(true)
    }

    @Test
    fun `오류 응답은 nullable data와 선택적인 details 항목 계약을 표현한다`() {
        val fields = AppResponseDocumentation.errorResponseFields()

        assertThat(fields.map { it.path }).containsExactly(
            "success",
            "data",
            "error",
            "error.code",
            "error.message",
            "error.details",
            "error.details[].field",
            "error.details[].message",
        )
        assertThat(fields.single { it.path == "data" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(true)
        assertThat(fields.single { it.path == "error" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(false)
        assertThat(fields.single { it.path == "error.details" }.isOptional).isFalse()
        assertThat(fields.single { it.path == "error.details[].field" }.isOptional).isTrue()
        assertThat(fields.single { it.path == "error.details[].message" }.isOptional).isTrue()
        assertThat(
            fields.single { it.path == "error.details[].field" }.attributes[DocsAttribute.CONTRACT_REQUIRED],
        ).isEqualTo(true)
        assertThat(
            fields.single { it.path == "error.details[].message" }.attributes[DocsAttribute.CONTRACT_REQUIRED],
        ).isEqualTo(true)
    }

    @Test
    fun `검증 오류 응답은 details 배열 예시를 제공한다`() {
        val details = AppResponseDocumentation.validationErrorResponseFields()
            .single { it.path == "error.details" }

        assertThat(details.attributes[DocsAttribute.EXAMPLE]).isEqualTo(
            listOf(mapOf("field" to "name", "message" to "이름은 필수입니다.")),
        )
    }
}
