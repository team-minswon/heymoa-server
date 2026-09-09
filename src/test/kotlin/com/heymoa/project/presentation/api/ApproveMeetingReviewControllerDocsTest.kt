package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.MeetingApprovalResult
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
                    it.requestId == DocsFixtures.ANALYSIS_ID && it.relations.size == 1 &&
                        it.effects.updates.single().assignee?.value == "담당 원문" &&
                        it.effects.updates.single().due?.value == null &&
                        it.effects.additions.single().assigneeText == "담당 원문"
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
            put("kind", "DEPENDS_ON").put("label", "의존").put("definitionVersion", 1)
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
            putObject("assignee").put("value", "담당 원문")
            putObject("due").putNull("value")
        }
        withArray("additions").addObject().apply {
            putObject("source").apply {
                putObject("item").put("type", "REVIEW").put("itemId", DocsFixtures.MEETING_ITEM_ID).put("revision", 1)
                putArray("citations").add(DocsFixtures.SEGMENT_ID)
            }
            put("assigneeText", "담당 원문").putNull("dueText")
        }
    }

    private fun requestFields(): List<FieldDescriptor> = buildList {
        add(tsidField("requestId", "승인 요청 식별자. 같은 ID 와 같은 본문의 재전송은 저장 결과로 수렴", DocsFixtures.ANALYSIS_ID))
        add(tsidField("workspaceId", "워크스페이스", DocsFixtures.WORKSPACE_ID))
        add(tsidField("projectId", "회의가 속한 프로젝트", DocsFixtures.PROJECT_ID))
        add(version("descriptionRevision", "비교 시점의 프로젝트 설명 판", 0))
        add(version("approvalVersion", "비교 시점의 프로젝트 승인 판", 0))
        add(tsidField("reviewId", "확정할 검토본", DocsFixtures.NOTE_ID))
        add(version("reviewRevision", "검토본의 현재 판", 1))
        add(fieldWithPath("comparison").description("승인 근거로 쓰는 비교 실행").docsField(JsonFieldType.OBJECT))
        add(tsidField("comparison.requestId", "비교 요청", DocsFixtures.ANALYSIS_ID))
        add(tsidField("comparison.runId", "비교 AI 실행", DocsFixtures.SESSION_ID))
        add(tsidField("comparison.resultVersion", "비교 성공 결과 판", DocsFixtures.SEGMENT_ID))
        add(fieldWithPath("relations").description("고른 관계. 없으면 빈 배열").docsField(JsonFieldType.ARRAY))
        reference("relations[].source", "관계 시작점")
        reference("relations[].target", "관계 끝점. 시작점과 같은 항목이면 409")
        add(text("relations[].kind", "관계 종류. 열린 문자열"))
        add(text("relations[].label", "생성 당시 표시 이름"))
        add(version("relations[].definitionVersion", "생성 당시 정의 버전", 1))
        add(text("relations[].reason", "승인한 이유"))
        add(text("relations[].conditions", "조건. 없으면 null", required = false, nullable = true))
        add(ids("relations[].citations", "회의 원본 발화 ID. 없으면 빈 배열", required = false))
        add(ids("relations[].approvedEvidence", "기존 승인 근거 ID. 없으면 빈 배열", required = false))
        add(fieldWithPath("updates").description("기존 승인 항목에 적용할 효과. 없으면 빈 배열").docsField(JsonFieldType.ARRAY))
        reference("updates[].target", "효과를 받을 승인 항목. 요청한 판이 현재 판이어야 함")
        add(fieldWithPath("updates[].support").description("효과를 뒷받침하는 검토 항목. 하나 이상").docsField(JsonFieldType.ARRAY))
        support("updates[].support[]")
        add(text("updates[].content", "승인 후 내용. 생략은 미변경", required = false))
        add(
            fieldWithPath(
                "updates[].current",
            ).description("승인 후 현재성. 생략은 미변경").docsField(JsonFieldType.BOOLEAN, optional = true),
        )
        add(
            fieldWithPath("updates[].taskStatus").description("승인 후 업무 상태. 생략은 미변경")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    enumValues = KnowledgeTaskStatus.entries.map {
                        it.name
                    },
                ),
        )
        change("updates[].assignee", "담당 원문")
        change("updates[].due", "기한 원문")
        add(fieldWithPath("additions").description("새 승인 항목으로 만들 검토 항목. 없으면 빈 배열").docsField(JsonFieldType.ARRAY))
        add(fieldWithPath("additions[].source").description("검토 출처").docsField(JsonFieldType.OBJECT))
        support("additions[].source")
        add(text("additions[].assigneeText", "담당 원문. 생략이나 null 이면 검토 항목 값", required = false, nullable = true))
        add(text("additions[].dueText", "기한 원문. 생략이나 null 이면 검토 항목 값", required = false, nullable = true))
    }

    private fun MutableList<FieldDescriptor>.reference(path: String, description: String) {
        add(fieldWithPath(path).description(description).docsField(JsonFieldType.OBJECT))
        add(
            fieldWithPath("$path.type").description("REVIEW 는 이번 검토본, APPROVED 는 기존 승인 항목")
                .docsField(JsonFieldType.STRING, enumValues = KnowledgeReferenceType.entries.map { it.name }),
        )
        add(tsidField("$path.itemId", "항목 ID", DocsFixtures.MEETING_ITEM_ID))
        add(version("$path.revision", "요청 시점의 항목 판", 1))
    }

    private fun MutableList<FieldDescriptor>.support(path: String) {
        reference("$path.item", "검토 항목 참조. type 은 REVIEW")
        add(ids("$path.citations", "회의 원본 발화 ID. 하나 이상"))
    }

    private fun MutableList<FieldDescriptor>.change(path: String, noun: String) {
        add(
            fieldWithPath(path).description("$noun 변경. 생략은 미변경, value null 은 해제")
                .docsField(JsonFieldType.OBJECT, optional = true),
        )
        add(text("$path.value", "$noun. null 은 해제", required = false, nullable = true))
    }

    private fun version(path: String, description: String, minimum: Int) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, minimum = minimum, format = "int64")

    private fun text(path: String, description: String, required: Boolean = true, nullable: Boolean = false) =
        fieldWithPath(path).description(description)
            .docsField(JsonFieldType.STRING, optional = !required, nullable = nullable, minLength = 1)

    private fun ids(path: String, description: String, required: Boolean = true) =
        fieldWithPath(path).description(description)
            .docsField(
                JsonFieldType.ARRAY,
                optional = !required,
                itemType = "string",
                itemPattern = "^[0-9A-HJKMNP-TV-Z]{13}$",
                itemExample = DocsFixtures.SEGMENT_ID,
            )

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
