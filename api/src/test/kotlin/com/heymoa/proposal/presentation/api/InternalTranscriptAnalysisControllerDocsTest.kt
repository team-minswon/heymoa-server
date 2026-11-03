@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.proposal.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetTranscriptAnalysisSnapshotService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.ProposalHeadProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.application.dto.TranscriptAnalysisSnapshot
import com.heymoa.proposal.application.dto.TranscriptAnalysisSnapshotQuery
import com.heymoa.proposal.application.dto.TranscriptSnapshotSegment
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.application.exception.TranscriptAnalysisSnapshotRangeInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.slot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class InternalTranscriptAnalysisControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var snapshotService: GetTranscriptAnalysisSnapshotService

    @Autowired
    private lateinit var applyService: ApplyTranscriptAnalysisRunService

    @Autowired
    private lateinit var runService: GetTranscriptAnalysisRunService

    private val snapshotDescription =
        "batch·직전 문맥·OPEN 명제 head를 조회합니다. 범위 입력이 잘못되면 400, 연속 범위 위반은 422, 노트가 없으면 404입니다."

    private val applyDescription =
        "runId 멱등 경계에서 명제 원장을 원자적으로 저장합니다. 같은 runId 재전송은 저장된 결과를 돌려주고, " +
            "거절된 run 은 같은 사유로 다시 거절합니다. 노트가 없으면 404, 모양이 다르면 400, 값이 계약을 어기면 422입니다."

    private val recoveryDescription =
        "PUT 결과가 불명일 때 run 의 결과를 회수합니다. 없는 runId 는 404, 거절된 run 은 REJECTED_INVALID 와 rejectionReason 을 실은 200 입니다."

    @Test
    fun `전사 분석 스냅샷을 조회한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, TranscriptAnalysisSnapshotQuery(1, 2, 1)) } returns
            snapshot(1, 2, 1).copy(language = Language.EN)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript-analysis-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "1")
                .queryParam("toSequence", "2")
                .queryParam("contextFromSequence", "1")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.batch.fromSequence").value(2))
            .andExpect(jsonPath("$.data.beforeSequence[0].sequence").value(1))
            .andExpect(jsonPath("$.data.proposals[0].revision").value(1))
            .andExpect(jsonPath("$.data.language").value("en"))
            .andExpect(jsonPath("$.data.snapshotKey").doesNotExist())
            .andExpect(jsonPath("$.data.proposals[0].ordinal").doesNotExist())
            .andDo(
                document(
                    identifier = "getTranscriptAnalysisSnapshot_Success",
                    resourceDetails = resource(
                        "전사 분석 스냅샷 조회",
                        snapshotDescription,
                        "TranscriptAnalysisSnapshotResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteId()),
                        queryParameters(
                            parameterWithName(
                                "afterSequence",
                            ).description("batch 배타적 하한").docsParameter(format = "int64", minimum = 0),
                            parameterWithName(
                                "toSequence",
                            ).description("batch 포함 상한").docsParameter(format = "int64", minimum = 1),
                            parameterWithName("contextFromSequence")
                                .description("beforeSequence 시작 sequence. batch 가 1부터 시작하면 생략")
                                .docsParameter(optional = true, format = "int64", minimum = 1),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.noteId").type(JsonFieldType.STRING).description("노트 식별자"),
                                fieldWithPath("data.language").type(JsonFieldType.STRING)
                                    .description("최초 회의 시작 때 고정한 결과물 언어. 미설정과 옛 회의는 생략")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        optional = true,
                                        enumValues = Language.entries.map {
                                            it.code
                                        },
                                        example = "en",
                                    ),
                                fieldWithPath(
                                    "data.maxSequence",
                                ).type(JsonFieldType.NUMBER).description("현재 최대 sequence"),
                                fieldWithPath("data.meetingEnded").type(JsonFieldType.BOOLEAN).description("회의 종료 여부"),
                                fieldWithPath(
                                    "data.boundarySequence",
                                ).type(JsonFieldType.NULL).description("종료 시점의 마지막 sequence. 진행 중이면 null"),
                                fieldWithPath("data.batch.fromSequence").description("batch 시작 sequence"),
                                fieldWithPath("data.batch.toSequence").description("batch 끝 sequence"),
                                fieldWithPath("data.batch.segments[].segmentId").description("세그먼트 식별자"),
                                fieldWithPath("data.batch.segments[].sequence").description("전사 sequence"),
                                fieldWithPath("data.batch.segments[].text").description("전사 본문"),
                                fieldWithPath(
                                    "data.batch.segments[].startedAtMs",
                                ).description("회의 축 시작 ms. 정렬 기준이 아니다"),
                                fieldWithPath("data.batch.segments[].endedAtMs").description("회의 축 종료 ms"),
                                fieldWithPath("data.beforeSequence[].segmentId").description("직전 문맥 세그먼트 식별자"),
                                fieldWithPath("data.beforeSequence[].sequence").description("전사 sequence"),
                                fieldWithPath("data.beforeSequence[].text").description("전사 본문"),
                                fieldWithPath("data.beforeSequence[].startedAtMs").description("회의 축 시작 ms"),
                                fieldWithPath("data.beforeSequence[].endedAtMs").description("회의 축 종료 ms"),
                                fieldWithPath("data.proposals[].proposalId").description("명제 식별자"),
                                fieldWithPath("data.proposals[].revision").description("head 판 번호"),
                                fieldWithPath("data.proposals[].kind").description("명제 종류"),
                                fieldWithPath("data.proposals[].status").description("명제 상태"),
                                fieldWithPath("data.proposals[].closeReason").description("닫힘 사유").optional(),
                                fieldWithPath("data.proposals[].content").description("head 판 본문"),
                                fieldWithPath("data.proposals[].createdSequence").description("명제가 태어난 sequence"),
                                fieldWithPath("data.proposals[].lastEvidenceSequence").description("마지막 인용 sequence"),
                                fieldWithPath("data.proposals[].aiSemanticRevisionCount").description("AI 가 고친 횟수"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `전사 분석 run 을 적용한다`() {
        every { applyService(any()) } returns result(TranscriptAnalysisRunStatus.APPLIED)

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.runId").value(RUN_ID))
            .andExpect(jsonPath("$.data.status").value("APPLIED"))
            .andExpect(jsonPath("$.data.appliedOperationCount").value(1))
            .andExpect(jsonPath("$.data.appliedAt").value("2026-08-21T01:02:04.000Z"))
            .andExpect(jsonPath("$.data.payloadHash").doesNotExist())
            .andDo(
                document(
                    identifier = "applyTranscriptAnalysisRun_Success",
                    resourceDetails = resource("전사 분석 run 적용", applyDescription, "TranscriptAnalysisRunResponse")
                        .requestSchema(Schema("ApplyTranscriptAnalysisRunRequest")),
                    snippets = arrayOf(
                        pathParameters(noteId(), runId()),
                        requestFields(
                            fieldWithPath(
                                "fromSequence",
                            ).description(
                                "batch 시작 sequence",
                            ).docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1),
                            fieldWithPath(
                                "toSequence",
                            ).description(
                                "batch 끝 sequence",
                            ).docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1),
                            fieldWithPath("deltas").description("판정 목록. 배열 순서가 곧 적용 순서").docsField(JsonFieldType.ARRAY),
                            fieldWithPath(
                                "deltas[].operation",
                            ).description("CREATE·AMEND·CORRECT·RETRACT·RESOLVE·REAFFIRM")
                                .docsField(JsonFieldType.STRING, example = "CREATE"),
                            fieldWithPath("deltas[].resultKind").description("CREATE 의 명제 종류").optional()
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = ProposalKind.entries.map {
                                        it.name
                                    },
                                ),
                            fieldWithPath(
                                "deltas[].content",
                            ).description("CREATE·AMEND·CORRECT 의 본문. NFC, code point 500 이하").optional()
                                .docsField(JsonFieldType.STRING, minLength = 1, maxLength = 500),
                            fieldWithPath("deltas[].targetProposalId").description("대상 명제. CREATE 외 전부").optional()
                                .docsField(
                                    JsonFieldType.STRING,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                ),
                            fieldWithPath(
                                "deltas[].expectedTargetRevision",
                            ).description("대상 명제의 head 판. 다르면 422").optional()
                                .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1),
                            fieldWithPath(
                                "deltas[].citations",
                            ).description(
                                "인용 0~3개. role 조합은 검증하지 않는다. RESOLVE 는 results 안에 둔다",
                            ).optional().docsField(JsonFieldType.ARRAY),
                            fieldWithPath("deltas[].citations[].segmentId").description("이 노트의 세그먼트")
                                .docsField(
                                    JsonFieldType.STRING,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                ),
                            fieldWithPath(
                                "deltas[].citations[].role",
                            ).description("SUPPORTS·REFUTES·CONDITIONS·RETRACTS 는 batch 안, REFERENCES 는 toSequence 이하")
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = listOf("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES"),
                                ),
                            subsectionWithPath(
                                "deltas[].citations[].metadata",
                            ).description("인용 metadata. JSON 객체, 서버는 해석하지 않는다").optional(),
                            fieldWithPath(
                                "deltas[].results",
                            ).description("RESOLVE 의 결과 명제 1~3개").optional().docsField(JsonFieldType.ARRAY),
                            fieldWithPath("deltas[].results[].resultKind").description("결과 명제 종류")
                                .docsField(
                                    JsonFieldType.STRING,
                                    enumValues = ProposalKind.entries.map {
                                        it.name
                                    },
                                ),
                            fieldWithPath(
                                "deltas[].results[].content",
                            ).description("결과 명제 본문").docsField(JsonFieldType.STRING, minLength = 1, maxLength = 500),
                            fieldWithPath(
                                "deltas[].results[].citations",
                            ).description("결과 명제의 인용 0~3개").docsField(JsonFieldType.ARRAY),
                            fieldWithPath("deltas[].results[].citations[].segmentId").description("이 노트의 세그먼트"),
                            fieldWithPath("deltas[].results[].citations[].role").description("인용 역할"),
                            subsectionWithPath(
                                "deltas[].results[].proposalMetadata",
                            ).description("결과 명제의 판 metadata").optional(),
                            subsectionWithPath(
                                "deltas[].metadata",
                            ).description("판정 metadata. JSON 객체, 서버는 해석하지 않는다").optional(),
                            subsectionWithPath(
                                "deltas[].proposalMetadata",
                            ).description("이 판정이 만드는 판의 metadata").optional(),
                            fieldWithPath("drops").description("적용 전에 버린 delta 의 사유").docsField(JsonFieldType.ARRAY),
                        ),
                        responseFields(*AppResponseDocumentation.successResponseFields(*runFields()).toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `전사 분석 run 을 복구 조회한다`() {
        every { runService(DocsFixtures.NOTE_ID, RUN_ID) } returns result(TranscriptAnalysisRunStatus.IN_PROGRESS)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.appliedAt").value(null))
            .andDo(
                document(
                    identifier = "getTranscriptAnalysisRun_Success",
                    resourceDetails = resource("전사 분석 run 복구 조회", recoveryDescription, "TranscriptAnalysisRunResponse"),
                    snippets = arrayOf(
                        pathParameters(noteId(), runId()),
                        responseFields(*AppResponseDocumentation.successResponseFields(*runFields()).toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `스냅샷 범위가 연속이 아니면 422 를 응답한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, TranscriptAnalysisSnapshotQuery(0, 1, null)) } throws
            TranscriptAnalysisSnapshotRangeInvalidException()
        documentSnapshotError(
            "TranscriptAnalysisSnapshotRangeInvalidException",
            422,
            "CONTEXT_SNAPSHOT_RANGE_INVALID",
            "0",
            "1",
        )
    }

    @Test
    fun `없는 노트의 스냅샷은 404 를 응답한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, TranscriptAnalysisSnapshotQuery(0, 1, null)) } throws
            NoteNotFoundException()
        documentSnapshotError("NoteNotFoundException", 404, "NOTE_NOT_FOUND", "0", "1")
    }

    @Test
    fun `스냅샷 범위 입력이 잘못되면 400 을 응답한다`() {
        documentSnapshotError("BadRequest", 400, "BAD_REQUEST", "-1", "0")
    }

    @Test
    fun `값이 계약을 어기는 apply 는 422 를 응답한다`() {
        documentApplyError(
            TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.TARGET_UNKNOWN),
            "TranscriptAnalysisApplyInvalidException",
            422,
            "CONTEXT_APPLY_INVALID",
            VALID_BODY,
        )
    }

    @Test
    fun `ai 의 버림 사유를 원래 이름으로 받는다`() {
        val command = slot<ApplyTranscriptAnalysisRunCommand>()
        every { applyService(capture(command)) } returns result(TranscriptAnalysisRunStatus.PARTIAL_RECORDED)

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    VALID_BODY.replace(
                        "\"SEMANTIC_UNIT_LIMIT\"",
                        "\"SCREENED_ANSWER\",\"SCREENED_JUDGE\",\"SCREENED_PRECISION\",\"UNPROCESSABLE\"",
                    ),
                ),
        )
            .andExpect(status().isOk)
        assertThat(command.captured.drops.map { it.name })
            .containsExactly("SCREENED_ANSWER", "SCREENED_JUDGE", "SCREENED_PRECISION", "UNPROCESSABLE")
    }

    // ai 가 버림 사유를 늘릴 때마다 server 가 요청 전체를 400 으로 거절하면 lane 이 멈춘다. 사유는 기록용이다.
    @Test
    fun `모르는 버림 사유는 UNKNOWN 으로 받는다`() {
        val command = slot<ApplyTranscriptAnalysisRunCommand>()
        every { applyService(capture(command)) } returns result(TranscriptAnalysisRunStatus.PARTIAL_RECORDED)

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY.replace("\"SEMANTIC_UNIT_LIMIT\"", "\"SEMANTIC_UNIT_LIMIT\",\"NOT_YET_KNOWN\"")),
        )
            .andExpect(status().isOk)
        assertThat(command.captured.drops.map { it.name }).containsExactly("SEMANTIC_UNIT_LIMIT", "UNKNOWN")
    }

    @Test
    fun `다른 노트의 runId 면 409 를 응답한다`() {
        documentApplyError(
            TranscriptAnalysisRunNoteMismatchException(),
            "TranscriptAnalysisRunNoteMismatchException",
            409,
            "CONTEXT_RUN_KEY_NOTE_MISMATCH",
            VALID_BODY,
        )
    }

    @Test
    fun `없는 노트의 apply 는 404 를 응답한다`() {
        documentApplyError(NoteNotFoundException(), "NoteNotFoundException", 404, "NOTE_NOT_FOUND", VALID_BODY)
    }

    @Test
    fun `모양이 계약과 다른 apply 는 400 을 응답한다`() {
        documentApplyError(
            null,
            "BadRequest",
            400,
            "BAD_REQUEST",
            """{"fromSequence":1,"toSequence":1,"deltas":[{"operation":"CREATE","citations":"x"}],"drops":[]}""",
        )
    }

    @Test
    fun `없는 run 복구 조회는 404 를 응답한다`() {
        every { runService(DocsFixtures.NOTE_ID, RUN_ID) } throws TranscriptAnalysisRunNotFoundException()
        documentRunError("TranscriptAnalysisRunNotFoundException", 404, "CONTEXT_RUN_NOT_FOUND")
    }

    @Test
    fun `거절된 run 복구 조회는 사유를 실어 200 을 응답한다`() {
        every { runService(DocsFixtures.NOTE_ID, RUN_ID) } returns result(TranscriptAnalysisRunStatus.REJECTED_INVALID)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("REJECTED_INVALID"))
            .andExpect(jsonPath("$.data.rejectionReason").value("TARGET_UNKNOWN"))
            .andExpect(jsonPath("$.data.appliedAt").value(null))
            .andDo(
                document(
                    identifier = "getTranscriptAnalysisRun_Rejected",
                    resourceDetails = resource("전사 분석 run 복구 조회", recoveryDescription, "TranscriptAnalysisRunResponse"),
                    snippets = arrayOf(
                        pathParameters(noteId(), runId()),
                        responseFields(*AppResponseDocumentation.successResponseFields(*runFields()).toTypedArray()),
                    ),
                ),
            )
    }

    private fun documentSnapshotError(suffix: String, httpStatus: Int, errorCode: String, after: String, to: String) {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript-analysis-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", after)
                .queryParam("toSequence", to),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "getTranscriptAnalysisSnapshot_$suffix",
                    resourceDetails = resource("전사 분석 스냅샷 조회", snapshotDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteId()),
                        queryParameters(
                            parameterWithName(
                                "afterSequence",
                            ).description("batch 배타적 하한").docsParameter(format = "int64", minimum = 0),
                            parameterWithName(
                                "toSequence",
                            ).description("batch 포함 상한").docsParameter(format = "int64", minimum = 1),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun documentApplyError(
        exception: RuntimeException?,
        suffix: String,
        httpStatus: Int,
        errorCode: String,
        body: String,
    ) {
        exception?.let { every { applyService(any()) } throws it }
        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "applyTranscriptAnalysisRun_$suffix",
                    resourceDetails = resource("전사 분석 run 적용", applyDescription, "AppErrorResponse")
                        .requestSchema(Schema("ApplyTranscriptAnalysisRunRequest")),
                    snippets = arrayOf(
                        pathParameters(noteId(), runId()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun documentRunError(suffix: String, httpStatus: Int, errorCode: String) {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}", DocsFixtures.NOTE_ID, RUN_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "getTranscriptAnalysisRun_$suffix",
                    resourceDetails = resource("전사 분석 run 복구 조회", recoveryDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteId(), runId()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun runFields() = arrayOf(
        fieldWithPath("data.runId").description("runId. heymoa-ai 가 발급한 TSID"),
        fieldWithPath(
            "data.status",
        ).description("IN_PROGRESS · APPLIED · PARTIAL_RECORDED · REJECTED_OUTPUT · REJECTED_INVALID"),
        fieldWithPath("data.rejectionReason")
            .description("거절 사유 식별자. REJECTED_INVALID 일 때만, 아니면 null. 값 집합은 서버가 정하고 계약이 아니다")
            .docsField(JsonFieldType.STRING, optional = true, nullable = true),
        fieldWithPath("data.appliedOperationCount").description("적용된 판정 수"),
        fieldWithPath("data.appliedSemanticUnitCount").description("적용된 의미 단위 수"),
        fieldWithPath("data.appliedAt").description("적용 시각. 진행 중이면 null").optional(),
    )

    private fun noteId() = tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)

    private fun runId() = parameterWithName("runId").description("runId. heymoa-ai 가 시도마다 발급하는 TSID")
        .docsParameter(pattern = DocsFixtures.TSID_PATTERN)

    private fun snapshot(afterSequence: Long, toSequence: Long, contextFromSequence: Long?) =
        TranscriptAnalysisSnapshot(
            noteId = DocsFixtures.NOTE_ID,
            afterSequence = afterSequence,
            toSequence = toSequence,
            maxSequence = toSequence,
            meetingEnded = false,
            boundarySequence = null,
            contextWindow = contextFromSequence?.let { start ->
                (start..afterSequence).map {
                    TranscriptSnapshotSegment(DocsFixtures.SEGMENT_ID, it, "앞 문맥 $it", 0, 100)
                }
            }.orEmpty(),
            batch = listOf(TranscriptSnapshotSegment("0HZX2K7M9Q4AC", toSequence, "결정합니다", 101, 200)),
            proposals = listOf(
                ProposalHeadProjection(PROPOSAL_ID, 1, ProposalKind.DECISION, ProposalStatus.OPEN, null, "결정합니다", 1, 1, 0),
            ),
        )

    private fun result(status: TranscriptAnalysisRunStatus) = TranscriptAnalysisRunResult(
        runId = RUN_ID,
        noteId = DocsFixtures.NOTE_ID,
        status = status,
        rejectionReason = if (status == TranscriptAnalysisRunStatus.REJECTED_INVALID) "TARGET_UNKNOWN" else null,
        appliedOperationCount = if (status == TranscriptAnalysisRunStatus.APPLIED) 1 else 0,
        appliedSemanticUnitCount = if (status == TranscriptAnalysisRunStatus.APPLIED) 1 else 0,
        appliedAt = if (status == TranscriptAnalysisRunStatus.APPLIED) Instant.parse("2026-08-21T01:02:04Z") else null,
        dropCount = 0,
        proposalIds = if (status == TranscriptAnalysisRunStatus.APPLIED) listOf(PROPOSAL_ID) else emptyList(),
    )

    private fun resource(summary: String, description: String, responseSchema: String) = resourceDetails()
        .tag("TranscriptAnalysis")
        .summary(summary)
        .description(description)
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val RUN_ID = "0J00000000DCS"
        private const val PROPOSAL_ID = "0HZX2K7M9Q4AD"
        private val VALID_BODY = """
            {"fromSequence":1,"toSequence":2,
             "deltas":[
               {"operation":"CREATE","resultKind":"DECISION","content":"결정합니다",
                "citations":[{"segmentId":"${DocsFixtures.SEGMENT_ID}","role":"SUPPORTS","metadata":{"confidence":0.9}}],
                "metadata":{"channel":"RECENT"},"proposalMetadata":{"rubric":"A"}},
               {"operation":"AMEND","targetProposalId":"$PROPOSAL_ID","expectedTargetRevision":1,"content":"결정을 고칩니다",
                "citations":[{"segmentId":"${DocsFixtures.SEGMENT_ID}","role":"SUPPORTS"}]},
               {"operation":"RESOLVE","targetProposalId":"0HZX2K7M9Q4AE","expectedTargetRevision":1,
                "results":[{"resultKind":"INSIGHT","content":"답","citations":[{"segmentId":"${DocsFixtures.SEGMENT_ID}","role":"SUPPORTS"}],"proposalMetadata":{}}]}
             ],
             "drops":["SEMANTIC_UNIT_LIMIT"]}
        """.trimIndent()
    }
}
