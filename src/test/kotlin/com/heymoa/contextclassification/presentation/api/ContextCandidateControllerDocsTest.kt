package com.heymoa.contextclassification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.contextclassification.application.GetContextCandidateRevisionsService
import com.heymoa.contextclassification.application.GetContextCandidatesService
import com.heymoa.contextclassification.application.dto.ContextCandidateEvidenceProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextCandidateViewerProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(ContextCandidateController::class)
class ContextCandidateControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getContextCandidatesService: GetContextCandidatesService

    @MockkBean
    private lateinit var getContextCandidateRevisionsService: GetContextCandidateRevisionsService

    @Test
    @WithMockMember
    fun `노트의 context candidate와 적용 범위를 조회한다`() {
        every {
            getContextCandidatesService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns viewerProjection()

        performList()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.candidates[0].candidateId").value(CANDIDATE_ID))
            .andExpect(jsonPath("$.data.candidates[0].revisionSource").value("LIVE"))
            .andExpect(jsonPath("$.data.candidates[0].closeReason").value(nullValue()))
            .andExpect(jsonPath("$.data.candidates[0].resolvesCandidateId").value(nullValue()))
            .andExpect(jsonPath("$.data.candidates[0].evidence[0].endedAtMs").value(1_900))
            .andExpect(jsonPath("$.data.appliedRanges[0].appliedAt").value(APPLIED_AT_TEXT))
            .andDo(
                document(
                    identifier = "getContextCandidates_Success",
                    resourceDetails = listResource("ContextCandidateSnapshotResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.candidates").description("candidate head 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *revisionFields(
                                    "data.candidates[]",
                                    "마지막 근거 전사 sequence. 후보 전체의 집계값이라 REAFFIRM 이 근거를 " +
                                        "더하면 전진한다. 이력 조회의 같은 이름 값과 다를 수 있다",
                                ).toTypedArray(),
                                fieldWithPath("data.appliedRanges").description("성공 적용 범위 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *rangeFields("data.appliedRanges[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getContextCandidatesService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        }
    }

    @Test
    @WithMockMember
    fun `context candidate revision history를 조회한다`() {
        every {
            getContextCandidateRevisionsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, CANDIDATE_ID)
        } returns ContextCandidateRevisionHistoryProjection(CANDIDATE_ID, listOf(resolvedRevision()))

        performHistory()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.candidateId").value(CANDIDATE_ID))
            .andExpect(jsonPath("$.data.revisions[0].operation").value("RESOLVE"))
            .andExpect(jsonPath("$.data.revisions[0].status").value("CLOSED"))
            .andExpect(jsonPath("$.data.revisions[0].closeReason").value("RESOLVED"))
            .andExpect(jsonPath("$.data.revisions[0].resolvesCandidateId").value(nullValue()))
            .andDo(
                document(
                    identifier = "getContextCandidateRevisions_Success",
                    resourceDetails = historyResource("ContextCandidateRevisionHistoryResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), candidateIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.candidateId", "candidate 식별자", CANDIDATE_ID),
                                fieldWithPath("data.revisions").description("revision 오름차순 history")
                                    .docsField(JsonFieldType.ARRAY),
                                *revisionFields(
                                    "data.revisions[]",
                                    "이 revision 시점의 마지막 근거 전사 sequence. revision 은 불변이라 뒤에 " +
                                        "REAFFIRM 이 근거를 더해도 이 값은 안 바뀐다. 목록 조회의 같은 이름 " +
                                        "값보다 작을 수 있고 그것이 정상이다",
                                ).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getContextCandidateRevisionsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, CANDIDATE_ID)
        }
    }

    @Test
    fun `인증 정보가 없으면 context candidate 조회를 거부한다`() {
        listOf(
            Triple(performList(), "getContextCandidates_Unauthorized", listResource("AppErrorResponse")),
            Triple(
                performHistory(),
                "getContextCandidateRevisions_Unauthorized",
                historyResource("AppErrorResponse"),
            ),
        ).forEach { (result, identifier, resource) ->
            result.andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                .andDo(
                    document(
                        identifier = identifier,
                        resourceDetails = resource,
                        snippets = arrayOf(
                            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                        ),
                    ),
                )
        }

        verify(exactly = 0) { getContextCandidatesService(any(), any()) }
        verify(exactly = 0) { getContextCandidateRevisionsService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `노트나 candidate에 접근할 수 없으면 같은 찾을 수 없음 응답을 반환한다`() {
        every { getContextCandidatesService(any(), any()) } throws NoteNotFoundException()
        performList().andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getContextCandidates_NoteNotFoundException",
                    resourceDetails = listResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        every { getContextCandidateRevisionsService(any(), any(), any()) } throws NoteNotFoundException()
        performHistory().andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getContextCandidateRevisions_NoteNotFoundException",
                    resourceDetails = historyResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), candidateIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun performList(): ResultActions = mockMvc.perform(
        get("/v1/notes/{noteId}/context-candidates", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun performHistory(): ResultActions = mockMvc.perform(
        get(
            "/v1/notes/{noteId}/context-candidates/{candidateId}/revisions",
            DocsFixtures.NOTE_ID,
            CANDIDATE_ID,
        ).accept(MediaType.APPLICATION_JSON),
    )

    private fun listResource(responseSchema: String) = resourceDetails()
        .tag("Context Candidates")
        .summary("context candidate 목록 조회")
        .description("노트 멤버가 OPEN/CLOSED candidate head와 성공 적용 범위를 조회한다.")
        .responseSchema(Schema(responseSchema))

    private fun historyResource(responseSchema: String) = resourceDetails()
        .tag("Context Candidates")
        .summary("context candidate revision history 조회")
        .description("노트 멤버가 candidate revision history와 전사 근거를 조회한다.")
        .responseSchema(Schema(responseSchema))

    private fun noteIdParameter() = tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)

    private fun candidateIdParameter() = tsidParameter("candidateId", "candidate 식별자", CANDIDATE_ID)

    // lastEvidenceSequence 는 목록과 이력에서 의미가 다르다. 같은 이름이라 설명을 갈라 싣지 않으면
    // REAFFIRM 뒤에 두 값이 달라지는 것이 버그로 신고된다 (ContextCandidateViewerQueryDaoImpl 의
    // useHeadLastEvidenceSequence).
    private fun revisionFields(prefix: String, lastEvidenceSequence: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.candidateId", "candidate 식별자", CANDIDATE_ID),
        numberField("$prefix.revision", "revision 번호", 1, 1),
        enumField(
            "$prefix.operation",
            "revision을 만든 operation",
            "CREATE",
            listOf("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE"),
        ),
        enumField("$prefix.revisionSource", "revision 생산 경로", "LIVE", listOf("LIVE")),
        enumField(
            "$prefix.kind",
            "candidate 종류",
            "QUESTION",
            listOf("AGENDA", "DECISION", "ACTION_ITEM", "ISSUE", "QUESTION", "STATUS_REPORT", "INSIGHT"),
        ),
        enumField("$prefix.status", "candidate 상태", "OPEN", listOf("OPEN", "CLOSED")),
        fieldWithPath("$prefix.closeReason").optional().description("닫힘 사유. OPEN이면 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                enumValues = listOf("RETRACTED", "RESOLVED"),
                example = "RETRACTED",
            ),
        fieldWithPath("$prefix.content").description("NFC candidate 본문")
            .docsField(JsonFieldType.STRING, example = "배포 일정을 확정해야 한다", minLength = 1, maxLength = 500),
        numberField("$prefix.createdSequence", "candidate가 만들어진 전사 sequence", 1, 1),
        numberField("$prefix.lastEvidenceSequence", lastEvidenceSequence, 2, 1),
        numberField("$prefix.aiSemanticRevisionCount", "AI 의미 revision 횟수", 0, 0, "int32"),
        fieldWithPath("$prefix.resolvesCandidateId").optional().description("해결한 Question 식별자. 아니면 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = QUESTION_ID,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
        fieldWithPath("$prefix.evidence").description("전사 근거 목록. 없으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField("$prefix.evidence[].segmentId", "근거 전사 segment 식별자", DocsFixtures.SEGMENT_ID),
        numberField("$prefix.evidence[].sequence", "근거 전사 sequence", 2, 1),
        numberField("$prefix.evidence[].startedAtMs", "회의 축 시작 좌표(ms)", 1_000, 0),
        numberField("$prefix.evidence[].endedAtMs", "회의 축 종료 좌표(ms)", 1_900, 0),
        fieldWithPath("$prefix.evidence[].text").description("불변 final 전사 text")
            .docsField(JsonFieldType.STRING, example = "배포 일정을 확정해야 합니다"),
        enumField(
            "$prefix.evidence[].role",
            "candidate와 근거의 관계",
            "SUPPORTS",
            listOf("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES"),
        ),
    )

    private fun rangeFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.runKey").description("분류 실행 멱등키. TSID 13자다")
            .docsField(
                JsonFieldType.STRING,
                example = RUN_KEY,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
        enumField(
            "$prefix.applyStatus",
            "성공 적용 상태",
            "APPLIED",
            listOf("APPLIED", "PARTIAL_RECORDED"),
        ),
        numberField("$prefix.fromSequence", "적용 범위 시작 sequence", 1, 1),
        numberField("$prefix.toSequence", "적용 범위 끝 sequence", 2, 1),
        numberField("$prefix.fromStartedAtMs", "시작 segment 회의 축 좌표(ms)", 1_000, 0),
        numberField("$prefix.toEndedAtMs", "끝 segment 회의 축 좌표(ms)", 1_900, 0),
        fieldWithPath("$prefix.rawDeltaSaturated").description("raw delta 상한 도달 여부")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath("$prefix.semanticUnitSaturated").description("semantic unit 상한 도달 여부")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        instantField("$prefix.appliedAt", "저장된 성공 적용 UTC millisecond 시각"),
    )

    private fun enumField(path: String, description: String, example: String, values: List<String>) =
        fieldWithPath(path).description(description)
            .docsField(JsonFieldType.STRING, example = example, enumValues = values)

    private fun numberField(
        path: String,
        description: String,
        example: Number,
        minimum: Number,
        format: String = "int64",
    ) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, example = example, format = format, minimum = minimum)

    private fun viewerProjection() = ContextCandidateViewerProjection(
        candidates = listOf(openRevision()),
        appliedRanges = listOf(
            ContextClassificationAppliedRangeProjection(
                runKey = RUN_KEY,
                fromSequence = 1,
                toSequence = 2,
                fromStartedAtMs = 1_000,
                toEndedAtMs = 1_900,
                applyStatus = ContextClassificationRunStatus.APPLIED,
                rawDeltaSaturated = false,
                semanticUnitSaturated = true,
                appliedAt = APPLIED_AT,
            ),
        ),
    )

    private fun openRevision() = revision(
        status = ContextCandidateStatus.OPEN,
        closeReason = null,
        operation = ContextCandidateOperation.CREATE,
        resolvesCandidateId = null,
    )

    private fun resolvedRevision() = revision(
        status = ContextCandidateStatus.CLOSED,
        closeReason = ContextCandidateCloseReason.RESOLVED,
        operation = ContextCandidateOperation.RESOLVE,
        resolvesCandidateId = null,
    )

    private fun revision(
        status: ContextCandidateStatus,
        closeReason: ContextCandidateCloseReason?,
        operation: ContextCandidateOperation,
        resolvesCandidateId: String?,
    ) = ContextCandidateRevisionProjection(
        candidateId = CANDIDATE_ID,
        revision = 1,
        kind = ContextCandidateKind.QUESTION,
        status = status,
        closeReason = closeReason,
        content = "배포 일정을 확정해야 한다",
        operation = operation,
        revisionSource = ContextCandidateRevisionSource.LIVE,
        evidenceLinks = listOf(
            ContextCandidateEvidenceProjection(
                segmentId = DocsFixtures.SEGMENT_ID,
                sequence = 2,
                role = ContextEvidenceRole.SUPPORTS,
                text = "배포 일정을 확정해야 합니다",
                startedAtMs = 1_000,
                endedAtMs = 1_900,
            ),
        ),
        createdSequence = 1,
        lastEvidenceSequence = 2,
        aiSemanticRevisionCount = 0,
        resolvesCandidateId = resolvesCandidateId,
    )

    private companion object {
        const val CANDIDATE_ID = "0HZX2K7M9Q4AP"
        const val QUESTION_ID = "0HZX2K7M9Q4AQ"
        const val RUN_KEY = "0J00000000RN1"
        const val APPLIED_AT_TEXT = "2026-07-14T01:02:03.123Z"
        val APPLIED_AT: Instant = Instant.parse(APPLIED_AT_TEXT)
    }
}
