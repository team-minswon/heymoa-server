package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.ReadActionContextService
import com.heymoa.analysis.application.dto.ActionContext
import com.heymoa.analysis.application.dto.ActionContextQuery
import com.heymoa.analysis.application.dto.ActionContextSegment
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.application.exception.ActionContextConflictException
import com.heymoa.analysis.application.exception.ActionContextLimitExceededException
import com.heymoa.analysis.application.exception.ActionContextSourceUnavailableException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.presentation.api.dto.ActionContextRequest
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

@WebMvcTest(ActionContextController::class)
class ActionContextControllerDocsTest : AbstractDocsTest() {
    @MockkBean private lateinit var read: ReadActionContextService

    @MockkBean private lateinit var assignees: AssigneeHandler

    private val note = DocsFixtures.NOTE_ID
    private val item = DocsFixtures.MEETING_ITEM_ID
    private val segment = DocsFixtures.SEGMENT_ID
    private val user = DocsFixtures.MEMBER_ID
    private val project = DocsFixtures.PROJECT_ID
    private val workspace = DocsFixtures.WORKSPACE_ID
    private val path = "/internal/v1/notes/{noteId}/review-items/{itemId}/action-context"

    @Test
    fun `제한 전사와 별도 화자 연결 사실의 내부 조회 계약을 생성합니다`() {
        val query = ActionContextQuery(user, workspace, project, note, item, 2, 2, 40, 20_000)
        every { assignees.resolve(any()) } returns mapOf(
            Assignee.speaker(note, "S1") to ResolvedAssignee.SpeakerLabel(note, "S1"),
        )
        every { read(query) } returns ActionContext(
            project,
            note,
            item,
            4,
            MeetingReviewItem(
                item,
                2,
                ProposalKind.ACTION_ITEM,
                "확인한 업무",
                true,
                listOf(ReviewCitation(segment, CitationRole.SUPPORTS)),
                ReviewOriginalProposalRef(item, 1),
                user,
                assignee = Assignee.speaker(note, "S1"),
                due = LocalDate.parse("2026-09-18"),
            ),
            listOf(ActionContextSegment(segment, 5, "직접 인용 원문", "S1", true, user, note, user, "확인된 이름")),
            false,
        )
        mockMvc.perform(request()).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.segmentBindings[0].userId").value(user))
            .andDo(
                document(
                    "getActionContext_Success",
                    resourceDetails = details().responseSchema(Schema("ActionContextResponse")),
                    snippets = arrayOf(
                        pathParameters(*paths()),
                        queryParameters(*parameters()),
                        responseFields(*fields()),
                    ),
                ),
            )
        verify(exactly = 1) { read(query) }
    }

    @Test
    fun `현재 항목 충돌 직접 근거 한도와 출처 오류를 구별해 문서화합니다`() {
        val errors = listOf(
            ActionContextConflictException() to 409,
            ActionContextLimitExceededException() to 422,
            ActionContextSourceUnavailableException() to 503,
            NoteNotFoundException() to 404,
            MeetingReviewNotFoundException() to 404,
        )
        errors.forEach { (error, code) ->
            every { read(any()) } throws error
            mockMvc.perform(request()).andExpect(status().`is`(code)).andDo(
                document(
                    "getActionContext_${error.javaClass.simpleName}",
                    resourceDetails = details().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(*paths()),
                        queryParameters(*parameters()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        }
    }

    @Test
    fun `잘못된 한도와 식별자는 저장 읽기 전에 거절합니다`() {
        mockMvc.perform(request().param("maxSegments", "0")).andExpect(status().isBadRequest).andDo(
            document(
                "getActionContext_BadRequest",
                resourceDetails = details().responseSchema(Schema("AppErrorResponse")),
                snippets = arrayOf(pathParameters(*paths()), queryParameters(*parameters())),
            ),
        )
        mockMvc.perform(request().param("maxCharacters", "100001")).andExpect(status().isBadRequest)
        mockMvc.perform(request().param("surroundingSegments", "21")).andExpect(status().isBadRequest)
        mockMvc.perform(
            get(path, "ZZZZZZZZZZZZZ", item).header("X-Internal-Token", "test-internal-token")
                .param(
                    "workspaceId",
                    workspace,
                ).param("projectId", project).param("requestedBy", user).param("revision", "2"),
        ).andExpect(status().isBadRequest)
        verify(exactly = 0) { read(any()) }
    }

    private fun request() = get(path, note, item).header("X-Internal-Token", "test-internal-token")
        .param("workspaceId", workspace).param("projectId", project).param("requestedBy", user).param("revision", "2")

    private fun details() = resourceDetails().tag("ActionContext").summary("액션 아이템의 제한 문맥 조회")
        .description("같은 DB 읽기에서 권한과 exact revision을 확인합니다. 직접 근거는 필수이며 주변만 잘릴 수 있습니다. 이력과 회의시각은 현재 null입니다.")

    private fun paths() = arrayOf(tsidParameter("noteId", "원본 회의", note), tsidParameter("itemId", "검토 항목", item))
    private fun parameters() = arrayOf(
        tsidParameter("requestedBy", "runtime 요청자", user),
        tsidParameter("workspaceId", "runtime workspace", workspace),
        tsidParameter("projectId", "선택 프로젝트. 회의 소속과 대조합니다", project),
        parameterWithName("revision").description("정확히 읽을 현재 항목 판")
            .docsParameter(minimum = 1, example = 2, format = "int64"),
        parameterWithName("surroundingSegments").description("각 직접 인용 sequence의 앞뒤 범위. 기본 2")
            .docsParameter(
                optional = true,
                minimum = 0,
                maximum = ActionContextRequest.MAX_SURROUNDING,
                format = "int32",
            ),
        parameterWithName("maxSegments").description("직접 근거를 포함한 최대 전사 수. 기본 40")
            .docsParameter(optional = true, minimum = 1, maximum = ActionContextRequest.MAX_SEGMENTS, format = "int32"),
        parameterWithName("maxCharacters").description("내용·전사·발화별 이름의 Unicode code point 한도. 기본 20000")
            .docsParameter(
                optional = true,
                minimum = 1,
                maximum = ActionContextRequest.MAX_CHARACTERS,
                format = "int32",
            ),
    )

    private fun fields() = arrayOf(
        *AppResponseDocumentation.successResponseFields().toTypedArray(),
        tsidField("data.projectId", "프로젝트", project), tsidField("data.noteId", "회의", note),
        tsidField("data.reviewId", "검토본", item), number("data.reviewRevision", "같은 읽기의 검토본 판"),
        fieldWithPath("data.item").description("현재 검토 항목").type(JsonFieldType.OBJECT),
        tsidField("data.item.itemId", "검토 항목", item), number("data.item.revision", "항목 판"),
        fieldWithPath("data.item.kind").description("포함된 액션 아이템만 반환합니다")
            .docsField(JsonFieldType.STRING, enumValues = listOf("ACTION_ITEM")),
        text("data.item.content", "검토한 내용"), bool("data.item.included", "항상 포함된 항목"),
        fieldWithPath("data.item.citations").description("전체 직접 인용").type(JsonFieldType.ARRAY),
        tsidField("data.item.citations[].segmentId", "직접 근거 전사", segment),
        fieldWithPath("data.item.citations[].role").description("저장된 인용 역할")
            .docsField(JsonFieldType.STRING, enumValues = CitationRole.entries.map { it.name }),
        fieldWithPath("data.item.originalProposalRef").description("원장 출처. 사람 추가 항목은 null")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField("data.item.originalProposalRef.proposalId", "원장 명제", item).optional(),
        number("data.item.originalProposalRef.revision", "원장 판").optional(),
        *assigneeFields("data.item.assignee", "현재 검토 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다"),
        dueField("data.item.due", "현재 검토 기한"),
        fieldWithPath("data.utterances").description("직접 근거와 제한 주변. 중복 없이 sequence 오름차순").type(JsonFieldType.ARRAY),
        tsidField("data.utterances[].id", "전사", segment), number("data.utterances[].sequence", "저장 순서"),
        text("data.utterances[].text", "원문. 문장 중간을 잘라 반환하지 않습니다"),
        fieldWithPath("data.segmentBindings").description("반환한 발화별 실제 연결 사실").type(JsonFieldType.ARRAY),
        tsidField("data.segmentBindings[].segmentId", "발화", segment),
        text("data.segmentBindings[].speakerLabel", "현재 저장된 화자 라벨", true),
        bool("data.segmentBindings[].confirmed", "사람 지정 존재 여부. 참여자 없음으로 확정한 경우도 true"),
        tsidField("data.segmentBindings[].participantId", "발화별 우선 지정 후 라벨 지정의 실제 참여자", user, nullable = true),
        tsidField("data.segmentBindings[].userId", "실제 연결 계정. 게스트 또는 미연결은 null", user, nullable = true),
        text("data.segmentBindings[].name", "저장된 참여자 이름. 계정을 추정하는 키가 아닙니다", true),
        fieldWithPath("data.history").description("이력 제공 불가로 현재 null. 빈 이력을 합성하지 않습니다")
            .docsField(
                JsonFieldType.ARRAY,
                optional = true,
                contractRequired = true,
                nullable = true,
                itemType = "object",
            ),
        fieldWithPath("data.meetingTime").description("확인된 제공 계약이 없어 현재 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "date-time",
            ),
        bool("data.truncated", "요청한 주변 범위가 개수 또는 문자 한도로 잘렸는지 여부"),
    )

    private fun number(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1)
    private fun text(path: String, description: String, nullable: Boolean = false) =
        fieldWithPath(path).description(description)
            .docsField(JsonFieldType.STRING, optional = nullable, contractRequired = nullable, nullable = nullable)
    private fun bool(path: String, description: String) =
        fieldWithPath(path).description(description).type(JsonFieldType.BOOLEAN)
}
