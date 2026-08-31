package com.heymoa.contextclassification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.contextclassification.application.GetContextCandidateOperationsService
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperationProjection
import com.heymoa.contextclassification.application.dto.ContextOperationCursor
import com.heymoa.contextclassification.application.dto.ContextOperationRevisionProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ContextOperationType
import com.heymoa.contextclassification.presentation.api.dto.ContextOperationCursorCodec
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
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(InternalContextCandidateOperationController::class)
class InternalContextCandidateOperationControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var operationsService: GetContextCandidateOperationsService

    @Test
    fun `후보 operation 피드를 반환한다`() {
        every { operationsService(DocsFixtures.NOTE_ID, SINCE_CURSOR, 100) } returns listOf(
            ContextCandidateOperationProjection(
                cursor = CREATE_CURSOR,
                operation = ContextOperationType.CREATE,
                candidateId = CANDIDATE_ID,
                revisions = listOf(
                    ContextOperationRevisionProjection(
                        candidateId = CANDIDATE_ID,
                        revision = 1,
                        kind = ContextCandidateKind.DECISION,
                        status = ContextCandidateStatus.OPEN,
                        closeReason = null,
                        content = "금요일에 배포한다",
                        createdSequence = 8,
                        evidence = listOf(
                            ContextCandidateDeliveryEvidence(DocsFixtures.SEGMENT_ID, 8, ContextEvidenceRole.SUPPORTS),
                        ),
                    ),
                ),
                addedEvidenceRevision = null,
                addedEvidence = emptyList(),
            ),
            ContextCandidateOperationProjection(
                cursor = REAFFIRM_CURSOR,
                operation = ContextOperationType.REAFFIRM,
                candidateId = CANDIDATE_ID,
                revisions = emptyList(),
                addedEvidenceRevision = 1,
                addedEvidence = listOf(
                    ContextCandidateDeliveryEvidence(DocsFixtures.SEGMENT_ID, 9, ContextEvidenceRole.SUPPORTS),
                ),
            ),
        )

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-candidate-operations", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", ContextOperationCursorCodec.encode(SINCE_CURSOR))
                .queryParam("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.operations[0].operation").value("CREATE"))
            .andExpect(
                jsonPath("$.data.operations[0].cursor").value(ContextOperationCursorCodec.encode(CREATE_CURSOR)),
            )
            .andExpect(jsonPath("$.data.operations[0].revisions[0].revision").value(1))
            .andExpect(jsonPath("$.data.operations[1].operation").value("REAFFIRM"))
            .andExpect(jsonPath("$.data.operations[1].addedEvidenceRevision").value(1))
            .andExpect(jsonPath("$.data.operations[1].addedEvidence[0].sequence").value(9))
            .andDo(
                document(
                    identifier = "getContextCandidateOperations_Success",
                    resourceDetails = internalResource(SUMMARY, DESCRIPTION, "ContextCandidateOperationsResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("since")
                                .description(
                                    "이 커서 이후의 operation만 반환. 생략하면 처음부터. " +
                                        "마지막 행의 cursor를 그대로 넘긴다 — 불투명 문자열이라 내용을 해석하지 않는다",
                                )
                                .docsParameter(
                                    optional = true,
                                    pattern = ContextOperationCursorCodec.PATTERN,
                                    example = SINCE_EXAMPLE,
                                ),
                            parameterWithName("limit").description("반환 건수; 1..500, 기본 100")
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
                                fieldWithPath("data.operations")
                                    .description("커서 이후의 operation 목록. 오래된 것부터, 각 행은 불변이다")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.operations[].cursor")
                                    .description("이 행의 커서. 다음 조회의 since로 그대로 넘긴다. 불투명 문자열이라 내용을 해석하지 않는다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        pattern = ContextOperationCursorCodec.PATTERN,
                                        example = SINCE_EXAMPLE,
                                    ),
                                fieldWithPath("data.operations[].operation")
                                    .description("후보 원장 operation 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextOperationType.entries.map { it.name },
                                        example = "CREATE",
                                    ),
                                tsidField(
                                    "data.operations[].candidateId",
                                    "operation의 대상 후보. RESOLVE면 닫힌 질문 후보다",
                                    CANDIDATE_ID,
                                ),
                                fieldWithPath("data.operations[].revisions")
                                    .description(
                                        "이 operation이 만든 revision들. REAFFIRM이면 빈 배열, RESOLVE면 질문을 닫는 revision 뒤에 결과 후보 revision들이 온다",
                                    )
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.operations[].revisions[].candidateId",
                                    "revision이 속한 후보",
                                    CANDIDATE_ID,
                                ),
                                fieldWithPath("data.operations[].revisions[].revision")
                                    .description("후보 내 revision 번호")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 1),
                                fieldWithPath("data.operations[].revisions[].kind")
                                    .description("후보 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextCandidateKind.entries.map { it.name },
                                        example = "DECISION",
                                    ),
                                fieldWithPath("data.operations[].revisions[].status")
                                    .description("revision 시점의 후보 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextCandidateStatus.entries.map { it.name },
                                        example = "OPEN",
                                    ),
                                fieldWithPath("data.operations[].revisions[].closeReason").optional()
                                    .description("닫힌 이유; OPEN이면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        enumValues = ContextCandidateCloseReason.entries.map { it.name },
                                        example = "RETRACTED",
                                    ),
                                fieldWithPath("data.operations[].revisions[].content")
                                    .description("revision 시점의 후보 본문")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        minLength = 1,
                                        maxLength = 500,
                                        example = "금요일에 배포한다",
                                    ),
                                fieldWithPath("data.operations[].revisions[].createdSequence")
                                    .description("후보가 태어난 전사 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 8),
                                fieldWithPath("data.operations[].revisions[].evidence")
                                    .description("이 operation이 이 revision에 붙인 근거. 이후 REAFFIRM이 더한 근거는 안 실린다")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.operations[].revisions[].evidence[].segmentId",
                                    "근거 전사 segment",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath("data.operations[].revisions[].evidence[].sequence")
                                    .description("근거 segment의 전사 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 8),
                                fieldWithPath("data.operations[].revisions[].evidence[].role")
                                    .description("근거 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextEvidenceRole.entries.map { it.name },
                                        example = "SUPPORTS",
                                    ),
                                fieldWithPath("data.operations[].addedEvidenceRevision").optional()
                                    .description(
                                        "addedEvidence가 붙은 revision 번호 — REAFFIRM 시점 후보의 head revision이다. " +
                                            "REAFFIRM이 아니면 null(revision 정보는 revisions[]에 있다)",
                                    )
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 1,
                                        example = 1,
                                    ),
                                fieldWithPath("data.operations[].addedEvidence")
                                    .description("REAFFIRM이 addedEvidenceRevision revision에 추가한 근거. REAFFIRM이 아니면 빈 배열")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.operations[].addedEvidence[].segmentId",
                                    "근거 전사 segment",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath("data.operations[].addedEvidence[].sequence")
                                    .description("근거 segment의 전사 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 9),
                                fieldWithPath("data.operations[].addedEvidence[].role")
                                    .description("근거 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = ContextEvidenceRole.entries.map { it.name },
                                        example = "SUPPORTS",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { operationsService(DocsFixtures.NOTE_ID, SINCE_CURSOR, 100) }
    }

    @Test
    fun `후보 operation 피드는 내부 토큰이 없으면 401이다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-candidate-operations", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getContextCandidateOperations_Unauthorized",
                    resourceDetails = internalResource(SUMMARY, DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `후보 operation 피드 입력 제약을 검증한다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-candidate-operations", "short")
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", "커서가 아닙니다!")
                .queryParam("limit", "501")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getContextCandidateOperations_BadRequest",
                    resourceDetails = internalResource(SUMMARY, DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("since").description("커서 형식")
                                .docsParameter(optional = true, pattern = ContextOperationCursorCodec.PATTERN),
                            parameterWithName("limit").description("1..500")
                                .docsParameter(optional = true, format = "int32", minimum = 1, maximum = 500),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { operationsService(any(), any(), any()) }
    }

    @Test
    fun `불투명 패턴은 통과해도 서버가 만든 커서가 아니면 400이다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-candidate-operations", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", "opaque_but_forged")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))

        verify(exactly = 0) { operationsService(any(), any(), any()) }
    }

    @Test
    fun `없는 노트면 404다`() {
        every { operationsService(DocsFixtures.NOTE_ID, null, 100) } throws NoteNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-candidate-operations", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getContextCandidateOperations_NoteNotFoundException",
                    resourceDetails = internalResource(SUMMARY, DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun internalResource(summary: String, description: String, responseSchema: String) = resourceDetails()
        .tag("InternalContextCandidateOperations")
        .summary(summary)
        .description(description)
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val SUMMARY = "AI 내부 — 후보 operation 증분 피드"
        private const val DESCRIPTION =
            "heymoa-ai가 후보 색인을 증분으로 쌓는 피드. 커서 이후의 operation을 오래된 순으로 준다. " +
                "각 행은 불변이라 같은 커서는 언제 읽어도 같은 내용을 낸다. X-Internal-Token 공유 시크릿 필요."
        private const val CANDIDATE_ID = "0K9GVJT2C4Q2A"
        private const val RUN_ID = "0K9GVJT2C4Q2B"
        private val SINCE_CURSOR = ContextOperationCursor(Instant.parse("2026-08-25T01:02:03.123456Z"), RUN_ID, 0)
        private val CREATE_CURSOR = ContextOperationCursor(Instant.parse("2026-08-25T01:02:04.123456Z"), RUN_ID, 1)
        private val REAFFIRM_CURSOR = ContextOperationCursor(Instant.parse("2026-08-25T01:02:05.123456Z"), RUN_ID, 2)
        private val SINCE_EXAMPLE = ContextOperationCursorCodec.encode(SINCE_CURSOR)
    }
}
