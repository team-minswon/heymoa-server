package com.heymoa.support.docs

import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName

fun tsidField(path: String, description: String, example: String): FieldDescriptor = fieldWithPath(path)
    .description(description)
    .docsField(
        type = JsonFieldType.STRING,
        example = example,
        pattern = DocsFixtures.TSID_PATTERN,
        minLength = 13,
        maxLength = 13,
    )

fun tsidParameter(name: String, description: String, example: String): ParameterDescriptor = parameterWithName(name)
    .description(description)
    .docsParameter(
        example = example,
        pattern = DocsFixtures.TSID_PATTERN,
        minLength = 13,
        maxLength = 13,
    )

fun instantField(path: String, description: String, nullable: Boolean = false): FieldDescriptor = fieldWithPath(path)
    .description(description)
    .docsField(
        type = JsonFieldType.STRING,
        nullable = nullable,
        example = DocsFixtures.OCCURRED_AT.toString(),
        format = "date-time",
    )
