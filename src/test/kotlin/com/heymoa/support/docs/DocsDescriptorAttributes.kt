package com.heymoa.support.docs

import com.epages.restdocs.apispec.ParameterDescriptorWithType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.snippet.Attributes

object DocsAttribute {
    const val NULLABLE = "docsNullable"
    const val EXAMPLE = "docsExample"
    const val ENUM = "docsEnum"
    const val FORMAT = "docsFormat"
    const val PATTERN = "docsPattern"
    const val MIN_LENGTH = "docsMinLength"
    const val MAX_LENGTH = "docsMaxLength"
    const val MINIMUM = "docsMinimum"
    const val MAXIMUM = "docsMaximum"
    const val CONTRACT_REQUIRED = "docsContractRequired"
}

fun FieldDescriptor.docsField(
    type: JsonFieldType,
    optional: Boolean = false,
    nullable: Boolean = false,
    example: Any? = null,
    enumValues: List<String> = emptyList(),
    format: String? = null,
    pattern: String? = null,
    minLength: Int? = null,
    maxLength: Int? = null,
    minimum: Number? = null,
    maximum: Number? = null,
    contractRequired: Boolean = false,
): FieldDescriptor {
    type(type)
    if (optional) optional()
    attributes(
        *docsAttributes(
            nullable,
            example,
            enumValues,
            format,
            pattern,
            minLength,
            maxLength,
            minimum,
            maximum,
            contractRequired,
        ),
    )
    return this
}

fun ParameterDescriptorWithType.docsParameter(
    optional: Boolean = false,
    nullable: Boolean = false,
    example: Any? = null,
    enumValues: List<String> = emptyList(),
    format: String? = null,
    pattern: String? = null,
    minLength: Int? = null,
    maxLength: Int? = null,
    minimum: Number? = null,
    maximum: Number? = null,
    contractRequired: Boolean = false,
): ParameterDescriptorWithType {
    if (optional) optional()
    attributes(
        *docsAttributes(
            nullable,
            example,
            enumValues,
            format,
            pattern,
            minLength,
            maxLength,
            minimum,
            maximum,
            contractRequired,
        ),
    )
    return this
}

fun ParameterDescriptor.docsParameter(
    optional: Boolean = false,
    nullable: Boolean = false,
    example: Any? = null,
    enumValues: List<String> = emptyList(),
    format: String? = null,
    pattern: String? = null,
    minLength: Int? = null,
    maxLength: Int? = null,
    minimum: Number? = null,
    maximum: Number? = null,
    contractRequired: Boolean = false,
): ParameterDescriptor {
    if (optional) optional()
    attributes(
        *docsAttributes(
            nullable,
            example,
            enumValues,
            format,
            pattern,
            minLength,
            maxLength,
            minimum,
            maximum,
            contractRequired,
        ),
    )
    return this
}

private fun docsAttributes(
    nullable: Boolean,
    example: Any?,
    enumValues: List<String>,
    format: String?,
    pattern: String?,
    minLength: Int?,
    maxLength: Int?,
    minimum: Number?,
    maximum: Number?,
    contractRequired: Boolean,
): Array<Attributes.Attribute> = buildList {
    add(Attributes.key(DocsAttribute.NULLABLE).value(nullable))
    example?.let { add(Attributes.key(DocsAttribute.EXAMPLE).value(it)) }
    if (enumValues.isNotEmpty()) add(Attributes.key(DocsAttribute.ENUM).value(enumValues))
    format?.let { add(Attributes.key(DocsAttribute.FORMAT).value(it)) }
    pattern?.let { add(Attributes.key(DocsAttribute.PATTERN).value(it)) }
    minLength?.let { add(Attributes.key(DocsAttribute.MIN_LENGTH).value(it)) }
    maxLength?.let { add(Attributes.key(DocsAttribute.MAX_LENGTH).value(it)) }
    minimum?.let { add(Attributes.key(DocsAttribute.MINIMUM).value(it)) }
    maximum?.let { add(Attributes.key(DocsAttribute.MAXIMUM).value(it)) }
    if (contractRequired) add(Attributes.key(DocsAttribute.CONTRACT_REQUIRED).value(true))
}.toTypedArray()
