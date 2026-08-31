package com.heymoa.support.docs

import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName

/**
 * [nullable]은 값이 `null`일 수 있다는 뜻이고 [optional]과 별개다. 참여자 응답의 `userId`처럼
 * **TSID이면서 null일 수 있는** 필드가 생겨 더했다 — 계정 없는 참여자에는 그 값이 없다.
 */
fun tsidField(
    path: String,
    description: String,
    example: String,
    optional: Boolean = false,
    nullable: Boolean = false,
    contractRequired: Boolean = false,
): FieldDescriptor = fieldWithPath(path)
    .description(description)
    .docsField(
        type = JsonFieldType.STRING,
        optional = optional,
        nullable = nullable,
        contractRequired = contractRequired,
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

/**
 * 공유·개인 챗봇 히스토리 공용 toolEvent 계약 (ToolEventResponse).
 * USER/ASSISTANT 항목에서 null이라 restdocs 검증상 optional이어야 하지만, 키는 항상 존재하므로
 * nullable≠optional 규칙대로 계약은 required다. 하위 필드도 같은 이유로 contractRequired다.
 */
fun toolEventFields(prefix: String): Array<FieldDescriptor> = arrayOf(
    fieldWithPath("${prefix}toolEvent").optional()
        .description("role=TOOL일 때만 값이 있는 구조화된 승인/도구 실행 기록 (그 외 null)")
        .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
    fieldWithPath("${prefix}toolEvent.tool").optional().description("도구 이름")
        .docsField(JsonFieldType.STRING, contractRequired = true, example = "linear.create_issue"),
    fieldWithPath("${prefix}toolEvent.decision").optional()
        .description("승인 확정 기록이면 결정, 실행 결과 기록이면 null")
        .docsField(
            JsonFieldType.STRING,
            nullable = true,
            contractRequired = true,
            enumValues = listOf("APPROVED", "REJECTED"),
            example = "APPROVED",
        ),
    fieldWithPath("${prefix}toolEvent.status").optional()
        .description("실행 결과 기록이면 상태, 승인 확정 기록이면 null")
        .docsField(
            JsonFieldType.STRING,
            nullable = true,
            contractRequired = true,
            enumValues = listOf("success", "error"),
            example = "success",
        ),
    fieldWithPath("${prefix}toolEvent.url").optional()
        .description("생성된 외부 리소스 링크 (없으면 null)")
        .docsField(
            JsonFieldType.STRING,
            nullable = true,
            contractRequired = true,
            example = "https://linear.app/heymoa/issue/APP-123",
        ),
)
