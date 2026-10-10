package com.heymoa.support.docs

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.snippet.Snippet

/** 에이전트용 내부 쓰기 경로가 공통으로 받는 쿼리 파라미터 `approvalId`·`requestedBy`. */
fun agentWriteQueryParameters(): Snippet = queryParameters(
    tsidParameter(
        "approvalId",
        "사람이 승인한 도구 호출의 13자리 TSID. 같은 승인으로 다시 오면 첫 응답을 그대로 돌려준다",
        DocsFixtures.AGENT_APPROVAL_ID,
    ),
    tsidParameter("requestedBy", "승인한 사람(채팅 소유자)의 13자리 TSID", DocsFixtures.MEMBER_ID),
)

/**
 * 에이전트용 쓰기 경로의 resource. [requestSchema] 는 본문이 있을 때만 줍니다 — 같은 operation 의 오류 문서에도 같은 값을
 * 줘야 생성기가 경로 해시로 이름을 짓지 않습니다.
 */
fun agentWriteResource(
    summary: String,
    description: String,
    responseSchema: String,
    requestSchema: String? = null,
): ResourceSnippetDetails {
    val details = resourceDetails()
        .tag("AgentWrite")
        .summary(summary)
        .description(
            "$description 앱 안 에이전트(heymoa-ai)가 사람이 승인한 도구 호출로 부르며 X-Internal-Token 이 필요하다. " +
                "`approvalId` 의 승인이 승인됐고 `requestedBy` 의 것이며 살아 있는 턴의 것이고 이 경로와 짝인 도구일 때만 " +
                "실행한다. 아니면 403 AGENT_APPROVAL_INVALID 다. 승인한 턴에 노트·프로젝트 카드를 붙였으면 대상이 카드 범위 " +
                "밖일 때 403 AGENT_SCOPE_DENIED 이고 승인은 쓰이지 않는다(일괄 쓰기는 그 항목만). " +
                "같은 `approvalId` 로 다시 오면 서비스를 부르지 않고 " +
                "첫 응답(성공이든 업무 오류든)을 그대로 돌려준다.",
        )
        .responseSchema(Schema(responseSchema))
    return requestSchema?.let { details.requestSchema(Schema(it)) } ?: details
}

/** 성공 응답의 `data.target` 과, 수정 쓰기면 `data.overwritten`. */
fun agentWriteFields(kind: AgentWriteTargetKind, id: String, patch: Boolean = false): List<FieldDescriptor> =
    listOfNotNull(
        fieldWithPath("data.target").description("무엇이 바뀌었는지. server 가 정한 값이다")
            .docsField(JsonFieldType.OBJECT),
        fieldWithPath("data.target.kind").description("바뀐 것의 종류")
            .docsField(
                JsonFieldType.STRING,
                example = kind.name,
                enumValues = AgentWriteTargetKind.entries.map { it.name },
            ),
        tsidField("data.target.id", "바뀐 것의 13자리 TSID. 참여자·검토·화자 지정은 노트 ID 다", id),
        if (patch) {
            fieldWithPath("data.overwritten")
                .description("승인 뒤 다른 사람이 바꾼 값을 덮은 필드 이름. 비어 있으면 아무것도 덮지 않았다")
                .docsField(JsonFieldType.ARRAY)
        } else {
            null
        },
    )

/**
 * 항목마다 따로 반영한 일괄 쓰기 응답의 `data.items`. 항목 본문은 [single] 단건 쓰기의 응답 본문과 같아 여기서 다시 펼치지 않습니다
 * — 성공 항목과 거절 항목의 모양이 갈려 한 스키마로 적으면 모든 필드가 선택이 됩니다.
 */
fun agentBatchWriteFields(single: String): List<FieldDescriptor> = listOf(
    fieldWithPath("data.items").description("요청 항목 순서대로의 결과. 일부 항목이 거절돼도 나머지는 반영된다")
        .docsField(JsonFieldType.ARRAY),
    fieldWithPath("data.items[].status")
        .description("그 항목의 HTTP 상태. 단건 쓰기로 보냈을 때와 같다(만들기 201, 바꾸기 200, 거절이면 4xx)")
        .docsField(JsonFieldType.NUMBER, example = 201, format = "int32"),
    subsectionWithPath("data.items[].body")
        .description(
            "그 항목을 단건 쓰기($single)로 보냈을 때와 같은 응답 본문(AppResponse). 성공이면 `data` 에 결과와 `target`, " +
                "거절이면 `error.code` 가 공개 경로와 같은 오류 코드다. 같은 승인으로 다시 오면 저장한 본문 그대로다",
        )
        .type(JsonFieldType.OBJECT),
)

/** 한 트랜잭션에서 여러 항목을 바꾼 수정 쓰기 응답의 `data.target` 과 `data.items`. */
fun agentBatchPatchFields(
    kind: AgentWriteTargetKind,
    id: String,
    itemKind: AgentWriteTargetKind,
    itemId: String,
): List<FieldDescriptor> = agentWriteFields(kind, id) + listOf(
    fieldWithPath("data.items").description("요청 항목 순서대로 바뀐 항목").docsField(JsonFieldType.ARRAY),
    fieldWithPath("data.items[].target").description("바뀐 항목").docsField(JsonFieldType.OBJECT),
    fieldWithPath("data.items[].target.kind").description("바뀐 항목의 종류")
        .docsField(
            JsonFieldType.STRING,
            example = itemKind.name,
            enumValues = AgentWriteTargetKind.entries.map { it.name },
        ),
    tsidField("data.items[].target.id", "바뀐 항목의 13자리 TSID", itemId),
    fieldWithPath("data.items[].overwritten")
        .description("그 항목에서 승인 뒤 다른 사람이 바꾼 값을 덮은 필드 이름. 비어 있으면 아무것도 덮지 않았다")
        .docsField(JsonFieldType.ARRAY),
)
