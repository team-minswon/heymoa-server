package com.heymoa.contextclassification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter
import com.heymoa.contextclassification.application.ApplyContextClassificationRunService
import com.heymoa.contextclassification.application.ContextApplyInvalidException
import com.heymoa.contextclassification.application.ContextClassificationRunResult
import com.heymoa.contextclassification.application.ContextRunKeyNoteMismatchException
import com.heymoa.contextclassification.application.ContextRunKeyPayloadMismatchException
import com.heymoa.contextclassification.application.ContextRunNotFoundException
import com.heymoa.contextclassification.application.ContextSnapshotRangeInvalidException
import com.heymoa.contextclassification.application.ContextSnapshotStaleException
import com.heymoa.contextclassification.application.ContextTerminalReplayException
import com.heymoa.contextclassification.application.GetContextClassificationRunService
import com.heymoa.contextclassification.application.GetContextClassificationSnapshotService
import com.heymoa.contextclassification.application.dto.ContextCandidateHead
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshot
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.presentation.api.dto.ApplyRunPayloadCodec
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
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

@WebMvcTest(InternalContextClassificationController::class)
@Import(ApplyRunPayloadCodec::class)
class InternalContextClassificationControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var snapshotService: GetContextClassificationSnapshotService

    @MockkBean
    private lateinit var applyService: ApplyContextClassificationRunService

    @MockkBean
    private lateinit var runService: GetContextClassificationRunService

    @Autowired
    private lateinit var payloadCodec: ApplyRunPayloadCodec

    @Test
    fun `분류 snapshot을 조회한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 1, 2, 1) } returns snapshot(1, 2, 1)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "1")
                .queryParam("toSequence", "2")
                .queryParam("contextFromSequence", "1")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.snapshotKey").value(HASH))
            .andExpect(jsonPath("$.data.batch.fromSequence").value(2))
            .andExpect(jsonPath("$.data.batch.toSequence").value(2))
            .andExpect(jsonPath("$.data.beforeSequence[0].sequence").value(1))
            .andExpect(jsonPath("$.data.candidates[0].revision").value(1))
            .andExpect(jsonPath("$.data.contextWindow").doesNotExist())
            .andExpect(jsonPath("$.data.candidateHeads").doesNotExist())
            .andExpect(jsonPath("$.data.afterSequence").doesNotExist())
            .andExpect(jsonPath("$.data.toSequence").doesNotExist())
            .andExpect(jsonPath("$.data.batch.segments[0].startedAtMs").value(101))
            .andExpect(jsonPath("$.data.batch.segments[0].endedAtMs").value(200))
            .andDo(
                document(
                    identifier = "getContextClassificationSnapshot_Success",
                    resourceDetails = resource(
                        "분류 snapshot 조회",
                        "일관된 batch·context·후보 head를 조회합니다.",
                        "ContextClassificationSnapshotResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("afterSequence").description("batch 배타적 하한")
                                .docsParameter(format = "int64", minimum = 0),
                            parameterWithName("toSequence").description("batch 포함 상한")
                                .docsParameter(format = "int64", minimum = 1),
                            parameterWithName("contextFromSequence")
                                .description("beforeSequence inclusive 시작; batch.fromSequence=1이면 생략")
                                .docsParameter(optional = true, format = "int64", minimum = 1),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.snapshotKey",
                                ).type(JsonFieldType.STRING).description("결정적 snapshot SHA-256"),
                                fieldWithPath(
                                    "data.schemaVersion",
                                ).type(JsonFieldType.NUMBER).description("snapshot 계약 버전"),
                                fieldWithPath(
                                    "data.noteId",
                                ).type(JsonFieldType.STRING).description("노트 식별자"),
                                fieldWithPath(
                                    "data.maxSequence",
                                ).type(JsonFieldType.NUMBER).description("현재 최대 sequence"),
                                fieldWithPath("data.meetingEnded").type(JsonFieldType.BOOLEAN).description("회의 종료 여부"),
                                fieldWithPath(
                                    "data.boundarySequence",
                                ).type(JsonFieldType.NULL).description("종료 경계; 진행 중이면 null"),
                                fieldWithPath("data.batch.fromSequence").description("batch 시작 sequence"),
                                fieldWithPath("data.batch.toSequence").description("batch 끝 sequence"),
                                fieldWithPath("data.batch.segments[].segmentId").description("batch segment 식별자"),
                                fieldWithPath("data.batch.segments[].sequence").description("batch segment sequence"),
                                fieldWithPath("data.batch.segments[].text").description("batch segment 본문"),
                                fieldWithPath("data.batch.segments[].startedAtMs")
                                    .description("회의 축 시작 ms. 정렬 기준이 아니다 — 재연결 drain 으로 sequence 와 어긋날 수 있다"),
                                fieldWithPath("data.batch.segments[].endedAtMs").description("회의 축 종료 ms"),
                                fieldWithPath("data.beforeSequence[].segmentId").description("직전 문맥 segment 식별자"),
                                fieldWithPath("data.beforeSequence[].sequence").description("직전 문맥 segment sequence"),
                                fieldWithPath("data.beforeSequence[].text").description("직전 문맥 segment 본문"),
                                fieldWithPath("data.beforeSequence[].startedAtMs").description("회의 축 시작 ms"),
                                fieldWithPath("data.beforeSequence[].endedAtMs").description("회의 축 종료 ms"),
                                fieldWithPath("data.candidates[].candidateId").description("후보 식별자"),
                                fieldWithPath("data.candidates[].ordinal").description("후보 순서"),
                                fieldWithPath("data.candidates[].revision").description("현재 revision"),
                                fieldWithPath("data.candidates[].kind").description("후보 종류"),
                                fieldWithPath("data.candidates[].status").description("후보 상태"),
                                fieldWithPath("data.candidates[].closeReason").description("종료 사유").optional(),
                                fieldWithPath("data.candidates[].content").description("현재 내용"),
                                fieldWithPath("data.candidates[].createdSequence").description("생성 sequence"),
                                fieldWithPath("data.candidates[].lastEvidenceSequence").description("마지막 근거 sequence"),
                                fieldWithPath("data.candidates[].aiSemanticRevisionCount")
                                    .description("AI 의미 revision 수"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `batch fromSequence 1은 contextFromSequence를 생략하고 beforeSequence가 비어 있다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 0, 1, null) } returns snapshot(0, 1, null)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "0")
                .queryParam("toSequence", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.batch.fromSequence").value(1))
            .andExpect(jsonPath("$.data.beforeSequence").isEmpty())
    }

    @Test
    fun `batch fromSequence 41은 beforeSequence 1부터 40까지 돌려준다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 40, 41, 1) } returns snapshot(40, 41, 1)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "40")
                .queryParam("toSequence", "41")
                .queryParam("contextFromSequence", "1"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.beforeSequence.length()").value(40))
            .andExpect(jsonPath("$.data.beforeSequence[0].sequence").value(1))
            .andExpect(jsonPath("$.data.beforeSequence[39].sequence").value(40))
    }

    @Test
    fun `batch fromSequence 42는 beforeSequence 2부터 41까지 돌려준다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 41, 42, 2) } returns snapshot(41, 42, 2)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "41")
                .queryParam("toSequence", "42")
                .queryParam("contextFromSequence", "2"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.beforeSequence.length()").value(40))
            .andExpect(jsonPath("$.data.beforeSequence[0].sequence").value(2))
            .andExpect(jsonPath("$.data.beforeSequence[39].sequence").value(41))
    }

    @Test
    fun `분류 run을 적용한다`() {
        every { applyService(any()) } returns result(ContextClassificationRunStatus.APPLIED)
        val body = validBody()

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("APPLIED"))
            .andExpect(jsonPath("$.data.payloadHash").value(HASH))
            .andExpect(jsonPath("$.data.conflictingPayloadHash").value(null))
            .andExpect(jsonPath("$.data.appliedOperationCount").value(1))
            .andExpect(jsonPath("$.data.appliedSemanticUnitCount").value(1))
            .andExpect(jsonPath("$.data.appliedAt").value("2026-08-21T01:02:04.000Z"))
            .andExpect(jsonPath("$.data.noteId").doesNotExist())
            .andExpect(jsonPath("$.data.appliedCount").doesNotExist())
            .andExpect(jsonPath("$.data.dropCount").doesNotExist())
            .andExpect(jsonPath("$.data.candidateIds").doesNotExist())
            .andDo(
                document(
                    identifier = "applyContextClassificationRun_Success",
                    resourceDetails = resource(
                        "분류 run 적용",
                        "runKey 멱등 경계에서 후보 ledger와 outbox를 원자적으로 저장합니다.",
                        "ContextClassificationRunResponse",
                    )
                        .requestSchema(Schema("ApplyRunRequest")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        requestFields(
                            fieldWithPath("schemaVersion").description("apply wire 버전 1"),
                            fieldWithPath("snapshotKey").description("조회한 snapshot SHA-256"),
                            fieldWithPath("payloadHash").description("payloadHash를 제외한 body 전체의 NFC-JCS-SHA256"),
                            fieldWithPath("fromSequence").description("batch 시작 sequence"),
                            fieldWithPath("toSequence").description("batch 끝 sequence"),
                            fieldWithPath("contextFromSequence").description("원 snapshot 이전 문맥 시작 sequence; 없으면 null"),
                            fieldWithPath("modelVersion").description("모델 버전"),
                            fieldWithPath("promptVersion").description("프롬프트 버전"),
                            fieldWithPath("tokenizerVersion").description("토크나이저 버전"),
                            fieldWithPath("shortlistVersion").description("shortlist 계약 버전"),
                            subsectionWithPath("renderedLineMap").description("모델 line과 segment provenance"),
                            subsectionWithPath("shortlist").description("후보 shortlist"),
                            fieldWithPath("rawDeltaCount").description("모델 원출력 delta 수"),
                            fieldWithPath("semanticUnitCount").description("의미 단위 수"),
                            subsectionWithPath("deltas").description("CREATE·AMEND·CORRECT·RETRACT·RESOLVE·REAFFIRM"),
                            subsectionWithPath("drops").description("적용 전 버린 delta 감사 입력"),
                            fieldWithPath("partialInvalid").description("일부 drop 여부"),
                            fieldWithPath("rawDeltaSaturated").description("원출력 상한 도달 여부"),
                            fieldWithPath("semanticUnitSaturated").description("의미 단위 상한 도달 여부"),
                            fieldWithPath("runStartedAt").description("UTC millisecond 시작 시각"),
                            fieldWithPath("runCompletedAt").description("UTC millisecond 종료 시각"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.runKey").description("멱등키. TSID 13자다"),
                                fieldWithPath("data.payloadHash").description("요청 payload SHA-256"),
                                fieldWithPath(
                                    "data.conflictingPayloadHash",
                                ).description("충돌 payload SHA-256").optional(),
                                fieldWithPath("data.status").description("terminal 상태"),
                                fieldWithPath("data.appliedOperationCount").description("적용 operation 수"),
                                fieldWithPath("data.appliedSemanticUnitCount").description("적용 의미 단위 수"),
                                fieldWithPath("data.appliedAt").description("terminal 적용 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `분류 run을 복구 조회한다`() {
        every { runService(DocsFixtures.NOTE_ID, RUN_KEY) } returns result(ContextClassificationRunStatus.IN_PROGRESS)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.payloadHash").value(HASH))
            .andExpect(jsonPath("$.data.conflictingPayloadHash").value(null))
            .andExpect(jsonPath("$.data.appliedOperationCount").value(0))
            .andExpect(jsonPath("$.data.appliedSemanticUnitCount").value(0))
            .andExpect(jsonPath("$.data.appliedAt").value(null))
            .andDo(
                document(
                    identifier = "getContextClassificationRun_Success",
                    resourceDetails = resource(
                        "분류 run 복구 조회",
                        "PUT 결과가 불명일 때 IN_PROGRESS 또는 terminal 결과를 회수합니다.",
                        "ContextClassificationRunResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.runKey").description("멱등키. TSID 13자다"),
                                fieldWithPath("data.payloadHash").description("요청 payload SHA-256"),
                                fieldWithPath(
                                    "data.conflictingPayloadHash",
                                ).description("충돌 payload SHA-256").optional(),
                                fieldWithPath("data.status").description("IN_PROGRESS 또는 terminal 상태"),
                                fieldWithPath("data.appliedOperationCount").description("적용 operation 수"),
                                fieldWithPath("data.appliedSemanticUnitCount").description("적용 의미 단위 수"),
                                fieldWithPath("data.appliedAt").description("terminal 적용 시각").optional(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `snapshot 범위가 올바르지 않으면 422를 응답한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 0, 1, null) } throws ContextSnapshotRangeInvalidException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "0")
                .queryParam("toSequence", "1"),
        )
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.error.code").value("CONTEXT_SNAPSHOT_RANGE_INVALID"))
            .andDo(
                document(
                    "getContextClassificationSnapshot_ContextSnapshotRangeInvalidException",
                    resourceDetails = resource("분류 snapshot 조회", "잘못된 연속 범위를 거절합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("afterSequence").description("batch 배타적 하한")
                                .docsParameter(format = "int64", minimum = 0),
                            parameterWithName("toSequence").description("batch 포함 상한")
                                .docsParameter(format = "int64", minimum = 1),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `없는 note의 snapshot 조회는 404를 응답한다`() {
        every { snapshotService(DocsFixtures.NOTE_ID, 0, 1, null) } throws NoteNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "0")
                .queryParam("toSequence", "1"),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    "getContextClassificationSnapshot_NoteNotFoundException",
                    resourceDetails = resource("분류 snapshot 조회", "노트가 없으면 snapshot을 중단합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("afterSequence").description("batch 배타적 하한")
                                .docsParameter(format = "int64", minimum = 0),
                            parameterWithName("toSequence").description("batch 포함 상한")
                                .docsParameter(format = "int64", minimum = 1),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `snapshot 범위 입력이 잘못되면 400을 응답한다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-snapshot", DocsFixtures.NOTE_ID)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("afterSequence", "-1")
                .queryParam("toSequence", "0"),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    "getContextClassificationSnapshot_BadRequest",
                    resourceDetails = resource("분류 snapshot 조회", "잘못된 snapshot 범위를 거절합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("afterSequence").description("0 이상")
                                .docsParameter(format = "int64", minimum = 0),
                            parameterWithName("toSequence").description("1 이상")
                                .docsParameter(format = "int64", minimum = 1),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `낡은 snapshot apply는 409를 응답한다`() {
        documentApplyError(ContextSnapshotStaleException(), 409, "CONTEXT_SNAPSHOT_STALE")
    }

    @Test
    fun `불변식 위반 apply는 422를 응답한다`() {
        documentApplyError(ContextApplyInvalidException(), 422, "CONTEXT_APPLY_INVALID")
    }

    @Test
    fun `같은 runKey의 payload가 다르면 409를 응답한다`() {
        documentApplyError(ContextRunKeyPayloadMismatchException(), 409, "CONTEXT_RUN_KEY_PAYLOAD_MISMATCH")
    }

    @Test
    fun `다른 note의 runKey면 409를 응답한다`() {
        documentApplyError(ContextRunKeyNoteMismatchException(), 409, "CONTEXT_RUN_KEY_NOTE_MISMATCH")
    }

    @Test
    fun `없는 note의 snapshot apply는 404를 응답한다`() {
        every { applyService(any()) } throws NoteNotFoundException()

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody()),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    "applyContextClassificationRun_NoteNotFoundException",
                    resourceDetails = resource("분류 run 적용", "노트가 없으면 apply를 중단합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `snapshot apply JSON이 잘못되면 400을 응답한다`() {
        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{"),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    "applyContextClassificationRun_BadRequest",
                    resourceDetails = resource("분류 run 적용", "JSON object가 아닌 apply 요청을 거절합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `없는 run 복구 조회는 404를 응답한다`() {
        every { runService(DocsFixtures.NOTE_ID, RUN_KEY) } throws ContextRunNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("CONTEXT_RUN_NOT_FOUND"))
            .andDo(
                document(
                    "getContextClassificationRun_ContextRunNotFoundException",
                    resourceDetails = resource("분류 run 복구 조회", "없는 runKey를 구분합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `복구 조회 runKey가 유효하지 않으면 400을 응답한다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context-classification/runs/{runKey}", DocsFixtures.NOTE_ID, "bad.key")
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    "getContextClassificationRun_BadRequest",
                    resourceDetails = resource("분류 run 복구 조회", "runKey는 opaque 영숫자·하이픈·밑줄 키입니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("opaque 멱등키")
                                .docsParameter(pattern = "^[A-Za-z0-9_-]{1,64}$", minLength = 1, maxLength = 64),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { runService(DocsFixtures.NOTE_ID, "bad.key") }
    }

    @Test
    fun `stale terminal 오류는 PUT과 recovery GET에서 같은 409 body를 replay한다`() {
        documentRecoveryTerminalReplay(
            409,
            "CONTEXT_SNAPSHOT_STALE",
            "분석 입력이 최신이 아닙니다.",
            "ContextSnapshotStaleException",
        )
    }

    @Test
    fun `invalid terminal 오류는 PUT과 recovery GET에서 같은 422 body를 replay한다`() {
        documentRecoveryTerminalReplay(
            422,
            "CONTEXT_APPLY_INVALID",
            "적용할 수 없는 요청입니다.",
            "ContextApplyInvalidException",
        )
    }

    private fun documentRecoveryTerminalReplay(
        httpStatus: Int,
        errorCode: String,
        message: String,
        identifierSuffix: String,
    ) {
        val body =
            """{"success":false,"data":null,"error":{"code":"$errorCode","message":"$message","details":null}}"""
        val replay = ContextTerminalReplayException(httpStatus, body)
        every { applyService(any()) } throws replay
        val firstResponse = mockMvc.perform(
            put("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody()),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andReturn().response.contentAsString

        every { runService(DocsFixtures.NOTE_ID, RUN_KEY) } throws replay
        val recoveredResponse = mockMvc.perform(
            get("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "getContextClassificationRun_$identifierSuffix",
                    resourceDetails = resource("분류 run 복구 조회", "저장된 terminal 오류를 그대로 재생합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
            .andReturn().response.contentAsString

        assertThat(recoveredResponse).isEqualTo(firstResponse).isEqualTo(body)
    }

    private fun documentApplyError(exception: RuntimeException, httpStatus: Int, errorCode: String) {
        every { applyService(any()) } throws exception

        mockMvc.perform(
            put("/internal/v1/notes/{noteId}/classification-runs/{runKey}", DocsFixtures.NOTE_ID, RUN_KEY)
                .header(InternalTokenAuthenticationFilter.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody()),
        )
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.error.code").value(errorCode))
            .andDo(
                document(
                    "applyContextClassificationRun_${exception.javaClass.simpleName}",
                    resourceDetails = resource("분류 run 적용", "apply 오류를 안정된 code로 구분합니다.", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                            parameterWithName("runKey").description("멱등키. TSID 13자다")
                                .docsParameter(pattern = "^[0-9A-HJKMNP-TV-Z]{13}$", minLength = 13, maxLength = 13),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun snapshot(afterSequence: Long, toSequence: Long, contextFromSequence: Long?) =
        ContextClassificationSnapshot(
            HASH,
            ContextClassificationSnapshotMaterial(
                1,
                DocsFixtures.NOTE_ID,
                afterSequence,
                toSequence,
                toSequence,
                false,
                null,
                contextFromSequence?.let { start ->
                    (start..afterSequence).map { sequence ->
                        ContextSnapshotSegment(DocsFixtures.SEGMENT_ID, sequence, "앞 문맥 $sequence", 0, 100)
                    }
                }.orEmpty(),
                listOf(ContextSnapshotSegment("0HZX2K7M9Q4AC", toSequence, "결정합니다", 101, 200)),
                listOf(
                    ContextCandidateHead(
                        "0HZX2K7M9Q4AD",
                        1,
                        1,
                        ContextCandidateKind.DECISION,
                        ContextCandidateStatus.OPEN,
                        null,
                        "결정합니다",
                        1,
                        1,
                        0,
                    ),
                ),
            ),
        )

    private fun result(status: ContextClassificationRunStatus) = ContextClassificationRunResult(
        RUN_KEY,
        DocsFixtures.NOTE_ID,
        HASH,
        null,
        status,
        if (status == ContextClassificationRunStatus.IN_PROGRESS) 0 else 1,
        if (status == ContextClassificationRunStatus.IN_PROGRESS) 0 else 1,
        if (status == ContextClassificationRunStatus.IN_PROGRESS) null else Instant.parse("2026-08-21T01:02:04Z"),
        0,
        if (status == ContextClassificationRunStatus.IN_PROGRESS) emptyList() else listOf(DocsFixtures.NOTE_ID),
    )

    private fun validBody(): String {
        val placeholder = "f".repeat(64)
        val body = """{"schemaVersion":1,"snapshotKey":"$HASH","payloadHash":"$placeholder",""" +
            """"fromSequence":1,"toSequence":1,"contextFromSequence":null,"modelVersion":"model-v1",""" +
            """"promptVersion":"prompt-v1",""" +
            """"tokenizerVersion":"tokenizer-v1","shortlistVersion":"v1",""" +
            """"renderedLineMap":[{"line":1,"source":"BATCH","segmentId":"${DocsFixtures.SEGMENT_ID}",""" +
            """"sequence":1,"startOffset":0,"endOffset":5,"renderedTextHash":"$HASH"}],"shortlist":[],""" +
            """"rawDeltaCount":1,"semanticUnitCount":1,"deltas":[{"outputOrdinal":0,"operation":"CREATE",""" +
            """"resultKind":"DECISION","content":"결정합니다","evidence":[{"role":"SUPPORTS","line":1}],""" +
            """"contextAnchors":[]}],"drops":[],"partialInvalid":false,"rawDeltaSaturated":false,""" +
            """"semanticUnitSaturated":false,"runStartedAt":"2026-08-21T01:02:03.123Z",""" +
            """"runCompletedAt":"2026-08-21T01:02:03.456Z"}"""
        return body.replace(placeholder, payloadCodec.canonicalize(body).sha256)
    }

    private fun resource(summary: String, description: String, responseSchema: String) = resourceDetails()
        .tag("ContextClassification")
        .summary(summary)
        .description(description)
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val RUN_KEY = "0J00000000DCS"
        private const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
