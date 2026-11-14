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

    /**
     * 배열 원소 수 상한. 원소 **타입**은 `fieldWithPath("xs[]")` 로 따로 적는다 —
     * 그것 없이는 생성 스키마의 `items` 가 `oneOf[object|boolean|string|number]` 가 되어
     * 생성 클라이언트가 `unknown[]` 을 만든다.
     */
    const val MAX_ITEMS = "docsMaxItems"

    /**
     * 배열 원소의 타입·제약. **`fieldWithPath("xs[]")` 로는 못 적는다** — REST Docs 는 스칼라
     * 배열에서 그 경로를 배열 자체로 보고 타입 불일치로 죽는다. 안 적으면 생성 스키마의
     * `items` 가 `oneOf[object|boolean|string|number]` 라 web 이 `unknown[]` 을 만든다.
     */
    const val ITEM_TYPE = "docsItemType"
    const val ITEM_PATTERN = "docsItemPattern"
    const val ITEM_EXAMPLE = "docsItemExample"
    const val ITEM_ENUM = "docsItemEnum"
    const val CONTRACT_REQUIRED = "docsContractRequired"

    /** 이 객체를 이 이름의 공유 스키마로 올린다. 처리는 [SharedSchemaHoister]. */
    const val SCHEMA_REF = "docsSchemaRef"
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
    maxItems: Int? = null,
    itemType: String? = null,
    itemPattern: String? = null,
    itemExample: Any? = null,
    itemEnumValues: List<String> = emptyList(),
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
            maxItems,
            itemType,
            itemPattern,
            itemExample,
            contractRequired,
            itemEnumValues,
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
    maxItems: Int? = null,
    itemType: String? = null,
    itemPattern: String? = null,
    itemExample: Any? = null,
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
            maxItems,
            itemType,
            itemPattern,
            itemExample,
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
    maxItems: Int? = null,
    itemType: String? = null,
    itemPattern: String? = null,
    itemExample: Any? = null,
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
            maxItems,
            itemType,
            itemPattern,
            itemExample,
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
    maxItems: Int?,
    itemType: String?,
    itemPattern: String?,
    itemExample: Any?,
    contractRequired: Boolean,
    itemEnumValues: List<String> = emptyList(),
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
    maxItems?.let { add(Attributes.key(DocsAttribute.MAX_ITEMS).value(it)) }
    itemType?.let { add(Attributes.key(DocsAttribute.ITEM_TYPE).value(it)) }
    itemPattern?.let { add(Attributes.key(DocsAttribute.ITEM_PATTERN).value(it)) }
    itemExample?.let { add(Attributes.key(DocsAttribute.ITEM_EXAMPLE).value(it)) }
    if (itemEnumValues.isNotEmpty()) add(Attributes.key(DocsAttribute.ITEM_ENUM).value(itemEnumValues))
    if (contractRequired) add(Attributes.key(DocsAttribute.CONTRACT_REQUIRED).value(true))
}.toTypedArray()
