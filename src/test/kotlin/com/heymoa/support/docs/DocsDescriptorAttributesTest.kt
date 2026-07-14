package com.heymoa.support.docs

import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName as restDocsParameterWithName

class DocsDescriptorAttributesTest {
    @Test
    fun `필드 문서 속성은 nullable 예시 enum과 제약 조건을 보존한다`() {
        val descriptor = fieldWithPath("data.status").docsField(
            type = JsonFieldType.STRING,
            nullable = true,
            example = "ACTIVE",
            enumValues = listOf("READY", "ACTIVE", "COMPLETED", "INTERRUPTED"),
            format = "transcription-status",
            pattern = "^[A-Z]+$",
            minLength = 5,
            maxLength = 11,
        )

        assertThat(descriptor.type).isEqualTo(JsonFieldType.STRING)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.NULLABLE, true)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.EXAMPLE, "ACTIVE")
        assertThat(descriptor.attributes).containsEntry(
            DocsAttribute.ENUM,
            listOf("READY", "ACTIVE", "COMPLETED", "INTERRUPTED"),
        )
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.FORMAT, "transcription-status")
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.PATTERN, "^[A-Z]+$")
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MIN_LENGTH, 5)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MAX_LENGTH, 11)
    }

    @Test
    fun `파라미터 문서 속성은 optional과 숫자 범위를 구분한다`() {
        val descriptor = parameterWithName("page").docsParameter(
            optional = true,
            example = 1,
            minimum = 1,
            maximum = 100,
        )

        assertThat(descriptor.optional).isTrue()
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.NULLABLE, false)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.EXAMPLE, 1)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MINIMUM, 1)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MAXIMUM, 100)
    }

    @Test
    fun `REST Docs 파라미터도 OpenAPI 보정 속성을 보존한다`() {
        val descriptor = restDocsParameterWithName("workspaceId").docsParameter(
            example = DocsFixtures.WORKSPACE_ID,
            pattern = DocsFixtures.TSID_PATTERN,
            minLength = 13,
            maxLength = 13,
        )

        assertThat(descriptor.attributes).containsEntry(DocsAttribute.EXAMPLE, DocsFixtures.WORKSPACE_ID)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.PATTERN, DocsFixtures.TSID_PATTERN)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MIN_LENGTH, 13)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MAX_LENGTH, 13)
    }
}
