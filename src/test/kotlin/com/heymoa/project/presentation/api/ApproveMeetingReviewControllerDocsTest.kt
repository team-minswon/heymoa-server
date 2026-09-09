package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.infra.ai.ProjectApprovalEffectsReader
import com.heymoa.project.infra.ai.ProjectComparisonApprovalReader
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
import org.springframework.context.annotation.Import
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
@Import(
    MeetingApprovalRequestReader::class,
    ProjectApprovalEffectsReader::class,
    ProjectComparisonApprovalReader::class,
)
class ApproveMeetingReviewControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var approve: ApproveMeetingReviewService

    private val description = "회의 시작자가 검토본을 확정합니다. 비교 제안 중 고른 관계·효과를 비교 결과와 같은 모양으로 보내면 " +
        "승인 항목·근거·관계·승인 기록을 한 트랜잭션으로 저장하고 검토본을 동결합니다. 같은 requestId 와 같은 본문의 재전송은 " +
        "저장한 결과로 수렴합니다. 포함된 검토 항목은 additions 나 updates.support 에 정확히 한 번 나와야 합니다. " +
        "프로젝트 판·검토본 판·비교 실행 결과·원본이 달라졌거나 판정이 빠지면 409, 회의 시작자가 아니면 403, 형식 오류는 400 입니다."

    @Test
    @WithMockMember
    fun `고른 관계와 효과로 회의를 확정합니다`() {
        val approved = KnowledgeReference(DocsFixtures.PROJECT_ID, 2)
        every { approve(any()) } returns MeetingApprovalResult(
            2,
            listOf(MeetingApprovedItem(KnowledgeReference(DocsFixtures.MEETING_ITEM_ID, 1), approved)),
            listOf(DocsFixtures.SESSION_ID),
            listOf(DocsFixtures.SEGMENT_ID),
        )
        perform("Success", body()).andExpect(jsonPath("$.data.approvalVersion").value(2))
        verify(exactly = 1) {
            approve(
                match {
                    it.requestId == DocsFixtures.ANALYSIS_ID && it.effects.additions.size == 1 &&
                        it.relations.size == 1
                },
            )
        }
    }

    @Test
    @WithMockMember
    fun `판이나 원본이 달라진 승인은 거절합니다`() {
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
                requestFields(requestFields() + ProjectComparisonDocumentation.selectionFields("", "고른")),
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
        put("workspaceId", DocsFixtures.WORKSPACE_ID)
        put("projectId", DocsFixtures.PROJECT_ID)
        put("descriptionRevision", 0)
        put("approvalVersion", 1)
        put("reviewId", DocsFixtures.NOTE_ID)
        put("reviewRevision", 3)
        putObject("comparison").put("requestId", DocsFixtures.ANALYSIS_ID).put("runId", DocsFixtures.SESSION_ID)
            .put("resultVersion", DocsFixtures.SEGMENT_ID)
        withArray("relations").addObject().apply {
            putObject("source").put("type", "REVIEW").put("itemId", DocsFixtures.MEETING_ITEM_ID).put("revision", 1)
            putObject("target").put("type", "APPROVED").put("itemId", DocsFixtures.PROJECT_ID).put("revision", 1)
            put("kind", "DEPENDS_ON").put("label", "의존").put("definitionVersion", 1).put("judgment", "PROPOSED")
            put("reason", "회의에서 확인한 의존").putNull("conditions")
            putArray("citations").add(DocsFixtures.SEGMENT_ID)
            putArray("approvedEvidence")
        }
        withArray("updates").addObject().apply {
            putObject("target").put("type", "APPROVED").put("itemId", DocsFixtures.PROJECT_ID).put("revision", 1)
            withArray("support").addObject().apply {
                putObject("item").put("type", "REVIEW").put("itemId", DocsFixtures.NOTE_ID).put("revision", 1)
                putArray("citations").add(DocsFixtures.SEGMENT_ID)
            }
            put("content", "보강한 결정").put("current", true).put("taskStatus", "OPEN")
            put("assigneeText", "담당 원문").putNull("dueText")
        }
        withArray("additions").addObject().apply {
            putObject("source").apply {
                putObject("item").put("type", "REVIEW").put("itemId", DocsFixtures.MEETING_ITEM_ID).put("revision", 1)
                putArray("citations").add(DocsFixtures.SEGMENT_ID)
            }
            put("assigneeText", "담당 원문").putNull("dueText")
        }
    }

    private fun requestFields(): List<FieldDescriptor> = listOf(
        tsidField("requestId", "승인 요청 식별자. 같은 ID 와 같은 본문의 재전송은 저장 결과로 수렴", DocsFixtures.ANALYSIS_ID),
        tsidField("workspaceId", "워크스페이스", DocsFixtures.WORKSPACE_ID),
        tsidField("projectId", "회의가 속한 프로젝트", DocsFixtures.PROJECT_ID),
        version("descriptionRevision", "비교 시점의 프로젝트 설명 판", 0),
        version("approvalVersion", "비교 시점의 프로젝트 승인 판", 0),
        tsidField("reviewId", "확정할 검토본", DocsFixtures.NOTE_ID),
        version("reviewRevision", "검토본의 현재 판", 1),
        fieldWithPath("comparison").description("승인 근거로 쓰는 비교 실행").docsField(JsonFieldType.OBJECT),
        tsidField("comparison.requestId", "비교 요청", DocsFixtures.ANALYSIS_ID),
        tsidField("comparison.runId", "비교 AI 실행", DocsFixtures.SESSION_ID),
        tsidField("comparison.resultVersion", "비교 성공 결과 판", DocsFixtures.SEGMENT_ID),
    )

    private fun version(path: String, description: String, minimum: Int) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, minimum = minimum, format = "int64")

    private fun responseFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("data.approvalVersion").description("확정 뒤 프로젝트 승인 판")
            .docsField(JsonFieldType.NUMBER, minimum = 1, format = "int64"),
        fieldWithPath("data.items").description("검토 항목 → 승인 항목 매핑").docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.items[].review").description("검토 항목 참조").docsField(JsonFieldType.OBJECT),
        tsidField("data.items[].review.itemId", "검토 항목", DocsFixtures.MEETING_ITEM_ID),
        version("data.items[].review.revision", "검토 항목 판", 1),
        fieldWithPath("data.items[].approved").description("승인 항목 참조. 재언급은 판이 오른 기존 항목")
            .docsField(JsonFieldType.OBJECT),
        tsidField("data.items[].approved.itemId", "승인 항목", DocsFixtures.PROJECT_ID),
        version("data.items[].approved.revision", "승인 항목 판", 1),
        fieldWithPath("data.relationIds").description("저장한 관계 ID")
            .docsField(JsonFieldType.ARRAY, itemType = "string", itemExample = DocsFixtures.SESSION_ID),
        fieldWithPath("data.evidenceIds").description("이 승인에서 만든 근거 ID")
            .docsField(JsonFieldType.ARRAY, itemType = "string", itemExample = DocsFixtures.SEGMENT_ID),
    )
}
