package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.node.ObjectNode

class ApproveMeetingReviewControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var approve: ApproveMeetingReviewService

    private val description = "노트 멤버가 검토본을 확정합니다. 결정·할 일은 포함되어 있고 projectSelected=true인 항목만 프로젝트에 반영합니다. " +
        "다른 종류의 기존 포함 정책은 유지합니다. 미선택 항목은 회의록에 남습니다. projectSelectionConfirmed=true를 요구하며 " +
        "옛 화면의 요청은 새로고침 안내와 함께 400으로 거절합니다. 검토본을 동결하고, 선택한 할 일 항목을 할 일로 승격하고, " +
        "포함 항목에 APPLY로 저장한 기존 할 일 변경 초안을 적용합니다. KEEP·제외 항목과 이미 반영한 APPLIED 이력은 적용하지 않습니다. " +
        "포함 항목의 대체 제안 중 검토에서 끝내기(END)로 저장한 기존 노드의 현재성을 끝내고(다른 확정이 이미 끝낸 노드는 " +
        "건너뜁니다), 최신 분석의 회의 안 관계 중 포함 항목끼리의 관계를 저장하고, 프로젝트 승인 판을 올리는 일을 한 트랜잭션으로 " +
        "씁니다. 할 일이 아닌 포함 항목은 확정된 검토 항목 자체가 지식 노드입니다. 같은 requestId 와 같은 본문의 재전송은 저장한 " +
        "결과로 수렴하며 업무를 재적용하지 않습니다. 검토본·대상 업무 판이 달라졌거나 같은 업무를 여러 항목에서 APPLY로 골랐거나 " +
        "분석이 준비되지 않았으면 전체 변경을 롤백하고 409입니다. 접근 권한이 없으면 거절하며 형식 오류는 400입니다."

    @Test
    @WithMockMember
    fun `검토본 판으로 회의를 확정합니다`() {
        val task = KnowledgeReference(DocsFixtures.PROJECT_ID, 1)
        every { approve(any()) } returns MeetingApprovalResult(
            2,
            listOf(MeetingApprovedItem(KnowledgeReference(DocsFixtures.MEETING_ITEM_ID, 1), task)),
            listOf(DocsFixtures.SESSION_ID),
            listOf(DocsFixtures.SEGMENT_ID),
        )
        perform("Success", body()).andExpect(jsonPath("$.data.approvalVersion").value(2))
        verify(exactly = 1) {
            approve(
                match {
                    it.requestId == DocsFixtures.ANALYSIS_ID && it.noteId == DocsFixtures.NOTE_ID &&
                        it.reviewRevision == 3L
                },
            )
        }
    }

    @Test
    @WithMockMember
    fun `판이 달라졌거나 분석이 준비되지 않은 확정은 거절합니다`() {
        every { approve(any()) } throws ProjectKnowledgeConflictException()
        perform("ProjectKnowledgeConflictException", body(), 409, "PROJECT_KNOWLEDGE_CONFLICT")
    }

    @Test
    @WithMockMember
    fun `잘못된 형식은 저장 전에 거절합니다`() {
        perform("BadRequest", body().put("reviewRevision", 0), 400, "BAD_REQUEST")
        verify(exactly = 0) { approve(any()) }
    }

    @Test
    @WithMockMember
    fun `명시적 선택을 확인하지 않은 옛 화면의 승인은 거절합니다`() {
        for (value in listOf(
            body().put("projectSelectionConfirmed", false),
            body().apply {
                remove("projectSelectionConfirmed")
            },
        )) {
            mockMvc.perform(
                post("/v1/notes/{noteId}/approval", DocsFixtures.NOTE_ID)
                    .contentType(MediaType.APPLICATION_JSON).content(value.toString()),
            ).andExpect(status().isBadRequest)
        }
        verify(exactly = 0) { approve(any()) }
    }

    private fun perform(suffix: String, body: ObjectNode, httpStatus: Int = 200, errorCode: String? = null) =
        mockMvc.perform(
            post("/v1/notes/{noteId}/approval", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body.toString()),
        ).andExpect(status().`is`(httpStatus)).also { result ->
            val snippets = mutableListOf<Snippet>(
                pathParameters(tsidParameter("noteId", "확정할 회의", DocsFixtures.NOTE_ID)),
                requestFields(requestFields()),
            )
            val details = resourceDetails().tag("MeetingApproval").summary("회의 승인").description(description)
                .requestSchema(Schema("MeetingApprovalRequest"))
            if (errorCode == null) {
                details.responseSchema(Schema("MeetingApprovalResponse"))
                snippets.add(
                    responseFields(*AppResponseDocumentation.successResponseFields(*responseFields()).toTypedArray()),
                )
            } else {
                result.andExpect(jsonPath("$.error.code").value(errorCode))
                details.responseSchema(Schema("ErrorResponse"))
                snippets.add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
            }
            result.andDo(document("approveMeetingReview_$suffix", details, snippets = snippets.toTypedArray()))
        }

    private fun body(): ObjectNode = objectMapper.createObjectNode().apply {
        put("requestId", DocsFixtures.ANALYSIS_ID)
        put("reviewId", DocsFixtures.NOTE_ID)
        put("reviewRevision", 3)
        put("projectSelectionConfirmed", true)
    }

    private fun requestFields(): List<FieldDescriptor> = listOf(
        tsidField("requestId", "확정 요청 식별자. 같은 ID 와 같은 본문의 재전송은 저장 결과로 수렴", DocsFixtures.ANALYSIS_ID),
        tsidField("reviewId", "확정할 검토본", DocsFixtures.NOTE_ID),
        version("reviewRevision", "검토본의 현재 판", 1),
        fieldWithPath("projectSelectionConfirmed").description("명시적 반영 선택을 확인한 새 화면의 승인 요청. true만 허용합니다")
            .docsField(JsonFieldType.BOOLEAN),
    )

    private fun version(path: String, description: String, minimum: Int) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, minimum = minimum, format = "int64")

    private fun responseFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("data.approvalVersion").description("확정 뒤 프로젝트 승인 판")
            .docsField(JsonFieldType.NUMBER, minimum = 1, format = "int64"),
        fieldWithPath("data.items").description("포함된 검토 항목 → 지식 참조 매핑").docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.items[].review").description("검토 항목 참조").docsField(JsonFieldType.OBJECT),
        tsidField("data.items[].review.itemId", "검토 항목", DocsFixtures.MEETING_ITEM_ID),
        version("data.items[].review.revision", "검토 항목 판", 1),
        fieldWithPath("data.items[].approved").description("지식 참조. 할 일 항목은 승격된 할 일, 나머지는 검토 항목 자신")
            .docsField(JsonFieldType.OBJECT),
        tsidField("data.items[].approved.itemId", "노드 또는 할 일", DocsFixtures.PROJECT_ID),
        version("data.items[].approved.revision", "노드의 동결 판 또는 할 일 판", 1),
        fieldWithPath("data.relationIds").description("이 확정이 저장한 관계 ID")
            .docsField(JsonFieldType.ARRAY, itemType = "string", itemExample = DocsFixtures.SESSION_ID),
        fieldWithPath("data.evidenceIds").description("이 확정의 근거 발화 ID")
            .docsField(JsonFieldType.ARRAY, itemType = "string", itemExample = DocsFixtures.SEGMENT_ID),
    )
}
