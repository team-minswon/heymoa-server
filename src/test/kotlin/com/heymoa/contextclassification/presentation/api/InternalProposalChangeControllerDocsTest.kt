@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.contextclassification.application.GetProposalChangesService
import com.heymoa.contextclassification.application.dto.ProposalChangeProjection
import com.heymoa.contextclassification.application.dto.ProposalChangeRevisionProjection
import com.heymoa.contextclassification.application.dto.ProposalCitationRef
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.operation.ProposalOperations
import com.heymoa.contextclassification.presentation.api.dto.ProposalChangeCursorCodec
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(InternalProposalChangeController::class)
class InternalProposalChangeControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var changesService: GetProposalChangesService

    @Test
    fun `명제 변경 피드를 반환한다`() {
        every { changesService(DocsFixtures.NOTE_ID, SINCE_CURSOR, 100) } returns listOf(
            ProposalChangeProjection(
                cursor = CREATE_CURSOR,
                operation = "CREATE",
                proposalId = PROPOSAL_ID,
                revisions = listOf(
                    ProposalChangeRevisionProjection(
                        proposalId = PROPOSAL_ID,
                        revision = 1,
                        kind = ContextCandidateKind.DECISION,
                        status = ContextCandidateStatus.OPEN,
                        closeReason = null,
                        content = "금요일에 배포한다",
                        originSequence = 8,
                        citations = listOf(
                            ProposalCitationRef(
                                DocsFixtures.SEGMENT_ID,
                                8,
                                ContextEvidenceRole.SUPPORTS,
                                """{"confidence": 0.9}""",
                            ),
                        ),
                        metadata = """{"rubric": "A"}""",
                    ),
                ),
                addedCitationsRevision = null,
                addedCitations = emptyList(),
                metadata = """{"channel": "RECENT"}""",
            ),
            ProposalChangeProjection(
                cursor = REAFFIRM_CURSOR,
                operation = "REAFFIRM",
                proposalId = PROPOSAL_ID,
                revisions = emptyList(),
                addedCitationsRevision = 1,
                addedCitations = listOf(
                    ProposalCitationRef(DocsFixtures.SEGMENT_ID, 9, ContextEvidenceRole.SUPPORTS, "{}"),
                ),
                metadata = "{}",
            ),
        )

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/proposal-changes", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", ProposalChangeCursorCodec.encode(SINCE_CURSOR))
                .queryParam("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.changes[0].operation").value("CREATE"))
            .andExpect(jsonPath("$.data.changes[0].cursor").value(ProposalChangeCursorCodec.encode(CREATE_CURSOR)))
            .andExpect(jsonPath("$.data.changes[0].metadata.channel").value("RECENT"))
            .andExpect(jsonPath("$.data.changes[0].revisions[0].citations[0].metadata.confidence").value(0.9))
            .andExpect(jsonPath("$.data.changes[1].addedCitationsRevision").value(1))
            .andDo(
                document(
                    identifier = "getProposalChanges_Success",
                    resourceDetails = internalResource("ProposalChangesResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("since")
                                .description("이 커서 이후만. 생략하면 처음부터. 마지막 행의 cursor 를 그대로 넘기는 불투명 문자열")
                                .docsParameter(
                                    optional = true,
                                    pattern = ProposalChangeCursorCodec.PATTERN,
                                    example = SINCE_EXAMPLE,
                                ),
                            parameterWithName("limit").description("반환 건수. 1..500, 기본 100")
                                .docsParameter(
                                    optional = true,
                                    format = "int32",
                                    minimum = 1,
                                    maximum = 500,
                                    example = 100,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.changes",
                                ).description("커서 이후의 변경. 오래된 것부터, 각 행은 불변").docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.changes[].cursor").description("이 행의 커서. 다음 조회의 since")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        pattern = ProposalChangeCursorCodec.PATTERN,
                                        example = SINCE_EXAMPLE,
                                    ),
                                fieldWithPath("data.changes[].operation").description("변경의 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ProposalOperations.all.map {
                                            it.name
                                        },
                                        example = "CREATE",
                                    ),
                                tsidField("data.changes[].proposalId", "변경의 대상 명제. RESOLVE 면 닫힌 질문", PROPOSAL_ID),
                                fieldWithPath(
                                    "data.changes[].revisions",
                                ).description("이 변경이 만든 판. REAFFIRM 이면 빈 배열, RESOLVE 면 닫힌 질문 뒤에 결과들")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.changes[].revisions[].proposalId", "판이 속한 명제", PROPOSAL_ID),
                                fieldWithPath(
                                    "data.changes[].revisions[].revision",
                                ).description(
                                    "판 번호",
                                ).docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 1),
                                fieldWithPath("data.changes[].revisions[].kind").description("명제 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextCandidateKind.entries.map {
                                            it.name
                                        },
                                        example = "DECISION",
                                    ),
                                fieldWithPath("data.changes[].revisions[].status").description("판 시점의 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextCandidateStatus.entries.map {
                                            it.name
                                        },
                                        example = "OPEN",
                                    ),
                                fieldWithPath(
                                    "data.changes[].revisions[].closeReason",
                                ).optional().description("닫힌 이유. OPEN 이면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        enumValues = ContextCandidateCloseReason.entries.map {
                                            it.name
                                        },
                                        example = "RETRACTED",
                                    ),
                                fieldWithPath("data.changes[].revisions[].content").description("판의 본문")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        minLength = 1,
                                        maxLength = 500,
                                        example = "금요일에 배포한다",
                                    ),
                                fieldWithPath(
                                    "data.changes[].revisions[].createdSequence",
                                ).description("명제가 태어난 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 8),
                                fieldWithPath(
                                    "data.changes[].revisions[].citations",
                                ).description("이 변경이 이 판에 더한 인용").docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.changes[].revisions[].citations[].segmentId",
                                    "인용한 세그먼트",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath(
                                    "data.changes[].revisions[].citations[].sequence",
                                ).description("세그먼트의 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 8),
                                fieldWithPath("data.changes[].revisions[].citations[].role").description("인용 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextEvidenceRole.entries.map {
                                            it.name
                                        },
                                        example = "SUPPORTS",
                                    ),
                                subsectionWithPath(
                                    "data.changes[].revisions[].citations[].metadata",
                                ).description("요청이 준 인용 metadata 그대로"),
                                subsectionWithPath(
                                    "data.changes[].revisions[].metadata",
                                ).description("요청이 준 판 metadata 그대로"),
                                fieldWithPath("data.changes[].addedCitationsRevision").optional()
                                    .description("REAFFIRM 이 인용을 더한 판. REAFFIRM 이 아니면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 1,
                                        example = 1,
                                    ),
                                fieldWithPath(
                                    "data.changes[].addedCitations",
                                ).description("REAFFIRM 이 더한 인용. 아니면 빈 배열").docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.changes[].addedCitations[].segmentId",
                                    "인용한 세그먼트",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath("data.changes[].addedCitations[].sequence").description("세그먼트의 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 9),
                                fieldWithPath("data.changes[].addedCitations[].role").description("인용 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextEvidenceRole.entries.map {
                                            it.name
                                        },
                                        example = "SUPPORTS",
                                    ),
                                subsectionWithPath(
                                    "data.changes[].addedCitations[].metadata",
                                ).description("요청이 준 인용 metadata 그대로"),
                                subsectionWithPath("data.changes[].metadata").description("요청이 준 판정 metadata 그대로"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { changesService(DocsFixtures.NOTE_ID, SINCE_CURSOR, 100) }
    }

    @Test
    fun `내부 토큰이 없으면 401 이다`() {
        mockMvc.perform(
            get(
                "/internal/v1/notes/{noteId}/proposal-changes",
                DocsFixtures.NOTE_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getProposalChanges_Unauthorized",
                    resourceDetails = internalResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `입력 제약을 어기거나 서버가 만든 커서가 아니면 400 이다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/proposal-changes", "short")
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", "커서가 아닙니다!")
                .queryParam("limit", "501")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getProposalChanges_BadRequest",
                    resourceDetails = internalResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName(
                                "since",
                            ).description(
                                "커서 형식",
                            ).docsParameter(optional = true, pattern = ProposalChangeCursorCodec.PATTERN),
                            parameterWithName(
                                "limit",
                            ).description(
                                "1..500",
                            ).docsParameter(optional = true, format = "int32", minimum = 1, maximum = 500),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/proposal-changes", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", "opaque_but_forged"),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { changesService(any(), any(), any()) }
    }

    @Test
    fun `없는 노트면 404 다`() {
        every { changesService(DocsFixtures.NOTE_ID, null, 100) } throws NoteNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/proposal-changes", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getProposalChanges_NoteNotFoundException",
                    resourceDetails = internalResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun internalResource(responseSchema: String) = resourceDetails()
        .tag("TranscriptAnalysis")
        .summary("AI 내부 — 명제 변경 증분 피드")
        .description(
            "heymoa-ai 가 자기 색인을 증분으로 쌓는 피드. 커서 이후의 변경을 오래된 순으로 준다. 각 행은 불변이라 같은 커서는 언제 읽어도 같다. X-Internal-Token 필요.",
        )
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val PROPOSAL_ID = "0K9GVJT2C4Q2A"
        private const val SINCE_CURSOR = 1024L
        private const val CREATE_CURSOR = 1025L
        private const val REAFFIRM_CURSOR = 1026L
        private val SINCE_EXAMPLE = ProposalChangeCursorCodec.encode(SINCE_CURSOR)
    }
}
