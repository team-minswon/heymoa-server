@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.contextclassification.application.GetProposalRevisionsService
import com.heymoa.contextclassification.application.GetProposalsService
import com.heymoa.contextclassification.application.dto.ProposalCitationProjection
import com.heymoa.contextclassification.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ProposalRevisionProjection
import com.heymoa.contextclassification.application.dto.ProposalViewerProjection
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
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

@WebMvcTest(ProposalController::class)
class ProposalControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getProposalsService: GetProposalsService

    @MockkBean
    private lateinit var getProposalRevisionsService: GetProposalRevisionsService

    @Test
    @WithMockMember
    fun `노트의 명제와 적용된 run 을 조회한다`() {
        every { getProposalsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns ProposalViewerProjection(
            proposals = listOf(revision(ContextCandidateStatus.OPEN, null, ContextCandidateOperation.CREATE)),
            runs = listOf(
                TranscriptAnalysisRunRangeProjection(RUN_ID, 1, 2, 1_000, 1_900, TranscriptAnalysisRunStatus.APPLIED, false, true, APPLIED_AT),
            ),
        )

        performList()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.proposals[0].proposalId").value(PROPOSAL_ID))
            .andExpect(jsonPath("$.data.proposals[0].resolvesProposalId").value(nullValue()))
            .andExpect(jsonPath("$.data.proposals[0].citations[0].endedAtMs").value(1_900))
            .andExpect(jsonPath("$.data.runs[0].appliedAt").value(APPLIED_AT_TEXT))
            .andDo(
                document(
                    identifier = "getProposals_Success",
                    resourceDetails = listResource("ProposalsResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.proposals",
                                ).description("명제 head 목록. OPEN·CLOSED 모두").docsField(JsonFieldType.ARRAY),
                                *revisionFields(
                                    "data.proposals[]",
                                    "명제 전체의 마지막 인용 sequence. REAFFIRM 이 인용을 더하면 전진한다",
                                ).toTypedArray(),
                                fieldWithPath("data.runs").description("적용된 run 의 구간").docsField(JsonFieldType.ARRAY),
                                *rangeFields("data.runs[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getProposalsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `명제의 판 이력을 조회한다`() {
        every { getProposalRevisionsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, PROPOSAL_ID) } returns
            ProposalRevisionHistoryProjection(
                PROPOSAL_ID,
                listOf(
                    revision(
                        ContextCandidateStatus.CLOSED,
                        ContextCandidateCloseReason.RESOLVED,
                        ContextCandidateOperation.RESOLVE,
                    ),
                ),
            )

        performHistory()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.proposalId").value(PROPOSAL_ID))
            .andExpect(jsonPath("$.data.revisions[0].operation").value("RESOLVE"))
            .andExpect(jsonPath("$.data.revisions[0].closeReason").value("RESOLVED"))
            .andDo(
                document(
                    identifier = "getProposalRevisions_Success",
                    resourceDetails = historyResource("ProposalRevisionHistoryResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), proposalIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.proposalId", "명제 식별자", PROPOSAL_ID),
                                fieldWithPath("data.revisions").description("판 오름차순 이력").docsField(JsonFieldType.ARRAY),
                                *revisionFields(
                                    "data.revisions[]",
                                    "이 판까지의 인용 중 마지막 sequence. REAFFIRM 이 같은 판에 인용을 더하면 올라간다",
                                ).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `인증 정보가 없으면 거부한다`() {
        listOf(
            Triple(performList(), "getProposals_Unauthorized", listResource("AppErrorResponse")),
            Triple(performHistory(), "getProposalRevisions_Unauthorized", historyResource("AppErrorResponse")),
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
        verify(exactly = 0) { getProposalsService(any(), any()) }
        verify(exactly = 0) { getProposalRevisionsService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `노트나 명제에 접근할 수 없으면 같은 찾을 수 없음 응답이다`() {
        every { getProposalsService(any(), any()) } throws NoteNotFoundException()
        performList().andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getProposals_NoteNotFoundException",
                    resourceDetails = listResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        every { getProposalRevisionsService(any(), any(), any()) } throws NoteNotFoundException()
        performHistory().andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getProposalRevisions_NoteNotFoundException",
                    resourceDetails = historyResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), proposalIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun performList(): ResultActions =
        mockMvc.perform(get("/v1/notes/{noteId}/proposals", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))

    private fun performHistory(): ResultActions = mockMvc.perform(
        get(
            "/v1/notes/{noteId}/proposals/{proposalId}/revisions",
            DocsFixtures.NOTE_ID,
            PROPOSAL_ID,
        ).accept(MediaType.APPLICATION_JSON),
    )

    private fun listResource(responseSchema: String) = resourceDetails()
        .tag("Proposals")
        .summary("명제 목록 조회")
        .description("노트 멤버가 명제 head 와 적용된 run 구간을 조회한다.")
        .responseSchema(Schema(responseSchema))

    private fun historyResource(responseSchema: String) = resourceDetails()
        .tag("Proposals")
        .summary("명제 판 이력 조회")
        .description("노트 멤버가 명제의 판 이력과 인용을 조회한다.")
        .responseSchema(Schema(responseSchema))

    private fun noteIdParameter() = tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)

    private fun proposalIdParameter() = tsidParameter("proposalId", "명제 식별자", PROPOSAL_ID)

    private fun revisionFields(prefix: String, lastEvidenceSequence: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.proposalId", "명제 식별자", PROPOSAL_ID),
        numberField("$prefix.revision", "판 번호", 1, 1),
        enumField("$prefix.operation", "판을 만든 변경", "CREATE", ContextCandidateOperation.entries.map { it.name }),
        enumField("$prefix.revisionSource", "판의 출처", "LIVE", ContextCandidateRevisionSource.entries.map { it.name }),
        enumField("$prefix.kind", "명제 종류", "QUESTION", ContextCandidateKind.entries.map { it.name }),
        enumField("$prefix.status", "명제 상태", "OPEN", ContextCandidateStatus.entries.map { it.name }),
        fieldWithPath("$prefix.closeReason").optional().description("닫힘 사유. OPEN 이면 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                enumValues = ContextCandidateCloseReason.entries.map {
                    it.name
                },
                example = "RETRACTED",
            ),
        fieldWithPath(
            "$prefix.content",
        ).description(
            "NFC 본문",
        ).docsField(JsonFieldType.STRING, example = "배포 일정을 확정해야 한다", minLength = 1, maxLength = 500),
        numberField("$prefix.createdSequence", "명제가 태어난 sequence", 1, 1),
        numberField("$prefix.lastEvidenceSequence", lastEvidenceSequence, 2, 1),
        numberField("$prefix.aiSemanticRevisionCount", "AI 가 고친 횟수", 0, 0, "int32"),
        fieldWithPath("$prefix.resolvesProposalId").optional().description("이 명제가 답한 QUESTION. 아니면 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = QUESTION_ID,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
        fieldWithPath("$prefix.citations").description("이 판의 인용. 없으면 빈 배열").docsField(JsonFieldType.ARRAY),
        tsidField("$prefix.citations[].segmentId", "인용한 세그먼트", DocsFixtures.SEGMENT_ID),
        numberField("$prefix.citations[].sequence", "세그먼트의 sequence", 2, 1),
        numberField("$prefix.citations[].startedAtMs", "회의 축 시작 ms", 1_000, 0),
        numberField("$prefix.citations[].endedAtMs", "회의 축 종료 ms", 1_900, 0),
        fieldWithPath(
            "$prefix.citations[].text",
        ).description("세그먼트 본문").docsField(JsonFieldType.STRING, example = "배포 일정을 확정해야 합니다"),
        enumField("$prefix.citations[].role", "인용 역할", "SUPPORTS", ContextEvidenceRole.entries.map { it.name }),
    )

    private fun rangeFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.runId").description("runId. TSID 13자")
            .docsField(
                JsonFieldType.STRING,
                example = RUN_ID,
                pattern = DocsFixtures.TSID_PATTERN,
                minLength = 13,
                maxLength = 13,
            ),
        enumField("$prefix.applyStatus", "적용 상태", "APPLIED", listOf("APPLIED", "PARTIAL_RECORDED")),
        numberField("$prefix.fromSequence", "구간 시작 sequence", 1, 1),
        numberField("$prefix.toSequence", "구간 끝 sequence", 2, 1),
        numberField("$prefix.fromStartedAtMs", "시작 세그먼트의 회의 축 ms", 1_000, 0),
        numberField("$prefix.toEndedAtMs", "끝 세그먼트의 회의 축 ms", 1_900, 0),
        fieldWithPath(
            "$prefix.rawDeltaSaturated",
        ).description("판정 수가 상한에 닿았는가").docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath(
            "$prefix.semanticUnitSaturated",
        ).description("의미 단위가 상한에 닿았는가").docsField(JsonFieldType.BOOLEAN, example = true),
        instantField("$prefix.appliedAt", "적용 시각"),
    )

    private fun enumField(path: String, description: String, example: String, values: List<String>) = fieldWithPath(
        path,
    ).description(description).docsField(JsonFieldType.STRING, example = example, enumValues = values)

    private fun numberField(
        path: String,
        description: String,
        example: Number,
        minimum: Number,
        format: String = "int64",
    ) = fieldWithPath(
        path,
    ).description(
        description,
    ).docsField(JsonFieldType.NUMBER, example = example, format = format, minimum = minimum)

    private fun revision(
        status: ContextCandidateStatus,
        closeReason: ContextCandidateCloseReason?,
        operation: ContextCandidateOperation,
    ) = ProposalRevisionProjection(
        proposalId = PROPOSAL_ID,
        revision = 1,
        kind = ContextCandidateKind.QUESTION,
        status = status,
        closeReason = closeReason,
        content = "배포 일정을 확정해야 한다",
        operation = operation,
        revisionSource = ContextCandidateRevisionSource.LIVE,
        citations = listOf(
            ProposalCitationProjection(
                DocsFixtures.SEGMENT_ID,
                2,
                ContextEvidenceRole.SUPPORTS,
                "배포 일정을 확정해야 합니다",
                1_000,
                1_900,
                "{}",
            ),
        ),
        originSequence = 1,
        lastCitedSequence = 2,
        aiSemanticRevisionCount = 0,
        resolvesProposalId = null,
        metadata = "{}",
    )

    private companion object {
        const val PROPOSAL_ID = "0HZX2K7M9Q4AP"
        const val QUESTION_ID = "0HZX2K7M9Q4AQ"
        const val RUN_ID = "0J00000000RN1"
        const val APPLIED_AT_TEXT = "2026-07-14T01:02:03.123Z"
        val APPLIED_AT: Instant = Instant.parse(APPLIED_AT_TEXT)
    }
}
