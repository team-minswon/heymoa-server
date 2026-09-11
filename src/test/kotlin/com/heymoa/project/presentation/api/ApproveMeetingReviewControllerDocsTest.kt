package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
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

@WebMvcTest(ApproveMeetingReviewController::class)
class ApproveMeetingReviewControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var approve: ApproveMeetingReviewService

    private val description = "회의 시작자가 검토본을 확정합니다. 검토본을 동결하고, 포함된 할 일 항목을 할 일로 승격하고, " +
        "endNodeIds 로 준 기존 노드의 현재성을 끝내고, 최신 분석의 회의 안 관계 중 포함 항목끼리의 관계를 저장하고, " +
        "프로젝트 승인 판을 올리는 일을 한 트랜잭션으로 씁니다. 할 일이 아닌 포함 항목은 확정된 검토 항목 자체가 지식 노드입니다. " +
        "같은 requestId 와 같은 본문의 재전송은 저장한 결과로 수렴합니다. 검토본 판이 달라졌거나, 최신 분석 요청의 RELATIONS " +
        "성공 결과가 없거나, 끝낼 노드가 이 프로젝트의 현재 노드가 아니면 409, 회의 시작자가 아니면 403, 형식 오류는 400 입니다."

    @Test
    @WithMockMember
    fun `검토본과 끝낼 노드로 회의를 확정합니다`() {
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
                        it.endNodeIds == listOf(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID)
                },
            )
        }
    }

    @Test
    @WithMockMember
    fun `판이나 끝낼 노드가 달라진 확정은 거절합니다`() {
        every { approve(any()) } throws ProjectKnowledgeConflictException()
        perform("ProjectKnowledgeConflictException", body(), 409, "PROJECT_KNOWLEDGE_CONFLICT")
    }

    @Test
    @WithMockMember
    fun `회의 시작자가 아니면 거절합니다`() {
        every { approve(any()) } throws NotMeetingStarterException()
        perform("NotMeetingStarterException", body(), 403, "NOT_MEETING_STARTER")
    }

    @Test
    @WithMockMember
    fun `잘못된 형식은 저장 전에 거절합니다`() {
        perform("BadRequest", body().put("reviewRevision", 0), 400, "BAD_REQUEST")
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
        putArray("endNodeIds").add(DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID)
    }

    private fun requestFields(): List<FieldDescriptor> = listOf(
        tsidField("requestId", "확정 요청 식별자. 같은 ID 와 같은 본문의 재전송은 저장 결과로 수렴", DocsFixtures.ANALYSIS_ID),
        tsidField("reviewId", "확정할 검토본", DocsFixtures.NOTE_ID),
        version("reviewRevision", "검토본의 현재 판", 1),
        fieldWithPath("endNodeIds")
            .description("현재성을 끝낼 기존 지식 노드 ID. 분석의 대체 제안에서 사람이 받은 것. 없으면 빈 배열")
            .docsField(
                JsonFieldType.ARRAY,
                itemType = "string",
                itemPattern = "^[0-9A-HJKMNP-TV-Z]{13}$",
                itemExample = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
            ),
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
