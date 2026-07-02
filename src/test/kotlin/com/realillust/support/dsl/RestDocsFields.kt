package com.realillust.support.dsl

import com.realillust.common.presentation.api.response.AppErrorType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

fun stringField(path: String, description: String, maxLength: Int? = null, required: Boolean = true): FieldDescriptor {
    val descriptor = fieldWithPath(path).type(JsonFieldType.STRING)
    val suffix = StringBuilder()
    if (maxLength != null) {
        suffix.append(" (최대 ${maxLength}자)")
    }
    descriptor.description(description + suffix.toString())

    val constraints = mutableListOf<Map<String, Any>>()
    if (required) {
        constraints.add(mapOf("name" to "NotBlank", "configuration" to emptyMap<String, Any>()))
    }
    if (maxLength != null) {
        constraints.add(mapOf("name" to "Size", "configuration" to mapOf("max" to maxLength)))
    }
    if (constraints.isNotEmpty()) {
        descriptor.attributes(
            org.springframework.restdocs.snippet.Attributes.key("validationConstraints").value(constraints),
        )
    }
    return descriptor
}

fun numberField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
    .type(JsonFieldType.NUMBER)
    .description(description)

fun booleanField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
    .type(JsonFieldType.BOOLEAN)
    .description(description)

fun objectField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
    .type(JsonFieldType.OBJECT)
    .description(description)

fun arrayField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
    .type(JsonFieldType.ARRAY)
    .description(description)

fun optionalStringField(path: String, description: String): FieldDescriptor = stringField(path, description)
    .optional()

fun optionalNumberField(path: String, description: String): FieldDescriptor = numberField(path, description)
    .optional()

fun optionalBooleanField(path: String, description: String): FieldDescriptor = booleanField(path, description)
    .optional()

fun nullField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
    .type(JsonFieldType.NULL)
    .description(description)

fun optionalNullField(path: String, description: String): FieldDescriptor = nullField(path, description)
    .optional()

fun ignoredField(path: String): FieldDescriptor = fieldWithPath(path).ignored()

fun appSuccessFields(): List<FieldDescriptor> = listOf(
    booleanField("success", "요청 성공 여부"),
    nullField("error", "성공 응답에서는 null"),
)

fun appErrorFields(errorType: AppErrorType): List<FieldDescriptor> = listOf(
    booleanField("success", "요청 성공 여부"),
    nullField("data", "실패 응답에서는 null"),
    stringField("error.code", "에러 코드: ${errorType.name}"),
    stringField("error.message", "에러 메시지: ${errorType.message}"),
    optionalNullField("error.details", "상세 에러 목록이 없으면 null"),
)
