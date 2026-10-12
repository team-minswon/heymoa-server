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
    )

fun tsidParameter(name: String, description: String, example: String): ParameterDescriptor = parameterWithName(name)
    .description(description)
    .docsParameter(
        example = example,
        pattern = DocsFixtures.TSID_PATTERN,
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
    *approvalCardFields(
        "${prefix}toolEvent.card",
        "승인 확정 기록이면 그 승인의 카드 내용 — 새로고침 뒤에도 승인·거절된 카드를 다시 그린다. " +
            "실행 결과 기록·옛 행·카드 없이 온 승인은 null",
    ),
)

/**
 * 승인 카드 내용 계약(ApprovalCardResponse, `tool_approval_request.card` 그대로). 값은 모두 표시용 글자다.
 * 부모가 null 일 수 있어 restdocs 검증상 optional 이지만 키는 항상 있으므로 계약은 required 다.
 */
fun approvalCardFields(path: String, description: String): Array<FieldDescriptor> {
    fun text(at: String, what: String, example: String, nullable: Boolean = false) = fieldWithPath(at).optional()
        .description(what)
        .docsField(JsonFieldType.STRING, nullable = nullable, contractRequired = true, example = example)
    fun texts(at: String, what: String) = fieldWithPath(at).optional().description(what)
        .docsField(JsonFieldType.ARRAY, nullable = true, contractRequired = true, itemType = "string")
    fun fields(at: String) = arrayOf(
        fieldWithPath(at).optional().description("항목 줄. 없으면 빈 배열")
            .docsField(JsonFieldType.ARRAY, contractRequired = true),
        text("$at[].label", "항목 이름", "라벨"),
        text("$at[].value", "바뀌지 않는 값", "배포", nullable = true),
        text("$at[].before", "바뀌는 값의 이전", "옛 제목", nullable = true),
        text("$at[].after", "바뀌는 값의 이후", "새 제목", nullable = true),
        texts("$at[].added", "목록에 더해지는 값"),
        texts("$at[].removed", "목록에서 빠지는 값"),
        texts("$at[].kept", "목록에 그대로 남는 값"),
    )
    return arrayOf(
        fieldWithPath(path).optional().description(description)
            .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
        text("$path.title", "카드 제목", "Linear 이슈를 만들까요?"),
        text("$path.target", "무엇에 하는가를 말하는 한 줄", "HeyMoa 팀", nullable = true),
        text("$path.warning", "주의 문구", "되돌릴 수 없습니다", nullable = true),
        *fields("$path.fields"),
        fieldWithPath("$path.body").optional().description("긴 본문 한 덩어리. 없으면 null")
            .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
        text("$path.body.label", "본문 이름", "설명"),
        text("$path.body.text", "본문", "배포 전 확인 사항"),
        fieldWithPath("$path.items").optional().description("여러 대상을 한 번에 승인할 때 대상마다 한 묶음. 없으면 null")
            .docsField(JsonFieldType.ARRAY, nullable = true, contractRequired = true),
        text("$path.items[].title", "대상 제목", "APP-123"),
        text("$path.items[].target", "대상 한 줄", "HeyMoa 팀", nullable = true),
        *fields("$path.items[].fields"),
    )
}
