package com.heymoa.support.docs

import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.snippet.Attributes

object AppResponseDocumentation {
    fun successResponseFields(
        vararg dataFields: FieldDescriptor,
        dataNullable: Boolean = false,
    ): List<FieldDescriptor> = listOf(
        fieldWithPath("success").description("요청 성공 여부").docsField(
            type = JsonFieldType.BOOLEAN,
            example = true,
        ),
        // nullable≠optional — data 키는 값이 null이어도 항상 존재하므로 계약상 required를 유지한다.
        fieldWithPath("data").description("성공 응답 데이터").docsField(
            type = JsonFieldType.OBJECT,
            optional = dataNullable,
            contractRequired = dataNullable,
            nullable = dataNullable,
        ),
        fieldWithPath("error").description("성공 시 null인 오류 정보").docsField(
            type = JsonFieldType.NULL,
            nullable = true,
        ),
    ) + dataFields

    fun errorResponseFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("success").description("요청 성공 여부").docsField(
            type = JsonFieldType.BOOLEAN,
            example = false,
        ),
        fieldWithPath("data").description("실패 시 null인 응답 데이터").docsField(
            type = JsonFieldType.NULL,
            nullable = true,
        ),
        fieldWithPath("error").description("오류 정보").docsField(JsonFieldType.OBJECT),
        fieldWithPath("error.code").description("애플리케이션 오류 코드").docsField(JsonFieldType.STRING),
        fieldWithPath("error.message").description("사용자에게 표시할 오류 메시지").docsField(JsonFieldType.STRING),
        fieldWithPath("error.details").description("필드별 오류 상세").docsField(
            type = JsonFieldType.VARIES,
            nullable = true,
        ),
        fieldWithPath("error.details[].field").description("오류가 발생한 필드").docsField(
            type = JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("error.details[].message").description("필드 오류 메시지").docsField(
            type = JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
        ),
    )

    fun validationErrorResponseFields(): List<FieldDescriptor> = errorResponseFields().map { descriptor ->
        if (descriptor.path == "error.details") {
            descriptor.attributes(
                Attributes.key(DocsAttribute.EXAMPLE).value(
                    listOf(mapOf("field" to "name", "message" to "이름은 필수입니다.")),
                ),
            )
        } else {
            descriptor
        }
    }
}
