package com.heymoa.transcription.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.GetCurrentTranscriptionSessionService
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.StartedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(TranscriptionSessionController::class)
class TranscriptionSessionControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var startService: StartTranscriptionSessionService

    @MockkBean
    private lateinit var getService: GetTranscriptionSessionService

    @MockkBean
    private lateinit var getCurrentService: GetCurrentTranscriptionSessionService

    @Test
    @WithMockMember
    fun `전사 세션을 시작한다`() {
        every { startService(startCommand(CLIENT_INSTANCE_ID)) } returns
            StartedTranscriptionSession(readySessionResult(), created = true)

        performStart(body = """{"clientInstanceId":"$CLIENT_INSTANCE_ID"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.sessionId").value(DocsFixtures.SESSION_ID))
            .andExpect(jsonPath("$.data.status").value("READY"))
            .andExpect(jsonPath("$.data.startedAt").isEmpty)
            .andExpect(jsonPath("$.data.endedAt").isEmpty)
            .andExpect(jsonPath("$.data.endReason").isEmpty)
            .andDo(
                document(
                    identifier = "startTranscriptionSession_Success",
                    resourceDetails = transcriptionResource(
                        "전사 세션 시작",
                        START_DESCRIPTION,
                        requestSchema = "StartTranscriptionSessionRequest",
                        responseSchema = "StartTranscriptionSessionResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(
                            fieldWithPath("clientInstanceId").type(JsonFieldType.STRING).optional()
                                .description("시작을 누른 브라우저 탭의 표시. 최대 64자. 없으면 탭을 가리지 않는다"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *sessionResponseFields("data", nullTimestamps = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { startService(startCommand(CLIENT_INSTANCE_ID)) }
    }

    @Test
    @WithMockMember
    fun `같은 사용자의 열린 세션이 있으면 새로 만들지 않고 그 세션을 돌려준다`() {
        every { startService(startCommand()) } returns
            StartedTranscriptionSession(readySessionResult(), created = false)

        performStart()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.sessionId").value(DocsFixtures.SESSION_ID))
            .andDo(
                document(
                    identifier = "startTranscriptionSession_Reused",
                    resourceDetails = transcriptionResource(
                        "전사 세션 시작",
                        START_DESCRIPTION,
                        requestSchema = "StartTranscriptionSessionRequest",
                        responseSchema = "StartTranscriptionSessionResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *sessionResponseFields("data", nullTimestamps = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `전사 세션을 조회한다`() {
        every {
            getService(DocsFixtures.MEMBER_ID, DocsFixtures.SESSION_ID)
        } returns completedSessionResult()

        performGet()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("COMPLETED"))
            .andExpect(jsonPath("$.data.endReason").value("CLIENT_DISCONNECTED"))
            .andDo(
                document(
                    identifier = "getTranscriptionSession_Success",
                    resourceDetails = transcriptionResource(
                        "전사 세션 조회",
                        "전사 세션의 현재 상태와 종료 정보를 조회한다. READY는 아직 연결 전이므로 startedAt·endedAt·endReason이 모두 null이다.",
                        responseSchema = "TranscriptionSessionResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(sessionIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *sessionResponseFields("data", nullTimestamps = false).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트의 현재 전사 세션을 조회한다`() {
        every {
            getCurrentService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns readySessionResult()

        performGetCurrent()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.sessionId").value(DocsFixtures.SESSION_ID))
            .andExpect(jsonPath("$.data.status").value("READY"))
            .andExpect(jsonPath("$.data.startedAt").isEmpty)
            .andDo(
                document(
                    identifier = "getCurrentTranscriptionSession_Success",
                    resourceDetails = transcriptionResource(
                        "현재 전사 세션 조회",
                        "노트의 현재 전사 세션(만료되지 않은 READY 또는 ACTIVE)을 조회한다. READY의 startedAt은 null이고, 현재 세션이 없으면 data가 null이다.",
                        responseSchema = "CurrentTranscriptionSessionNullableResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *currentSessionResponseFields("data").toTypedArray(),
                                dataNullable = true,
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getCurrentService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        }
    }

    @Test
    @WithMockMember
    fun `현재 전사 세션이 없으면 데이터가 null이다`() {
        every {
            getCurrentService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns null

        performGetCurrent()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data").value(nullValue()))

        verify(exactly = 1) {
            getCurrentService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        }
    }

    @Test
    @WithMockMember
    fun `전사 세션 시작의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
            ErrorCase(ProjectNotFoundException(), 404, "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            ErrorCase(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
            ErrorCase(
                ActiveTranscriptionSessionException(),
                409,
                "ACTIVE_TRANSCRIPTION_SESSION",
                "ActiveTranscriptionSessionException",
            ),
            // 남의 녹음이 열려 있지만 그 기기의 리스가 식었다. 워치독이 곧 닫으니 화면은 「잠시 뒤 다시」를 말한다
            ErrorCase(
                RecorderDisconnectedException(),
                409,
                "RECORDER_DISCONNECTED",
                "RecorderDisconnectedException",
            ),
            // 종료된 회의는 다시 녹음하지 않는다 (APP-214). 서버는 이미 이 409를 내고 있었는데
            // 계약에만 없어서, web의 생성 클라이언트와 MSW 목이 존재를 몰랐다.
            ErrorCase(
                MeetingAlreadyEndedException(),
                409,
                "MEETING_ALREADY_ENDED",
                "MeetingAlreadyEndedException",
            ),
        )

        cases.forEach { case ->
            every { startService(any()) } throws case.exception
            performStart().andDocumentError(
                case.status,
                case.code,
                "startTranscriptionSession_${case.suffix}",
                "전사 세션 시작",
                START_DESCRIPTION,
                requestSchema = "StartTranscriptionSessionRequest",
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `전사 세션 조회의 찾을 수 없음 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(
                TranscriptionSessionNotFoundException(),
                404,
                "TRANSCRIPTION_SESSION_NOT_FOUND",
                "TranscriptionSessionNotFoundException",
            ),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
            ErrorCase(ProjectNotFoundException(), 404, "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            ErrorCase(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )

        cases.forEach { case ->
            every { getService(any(), any()) } throws case.exception
            performGet().andDocumentError(
                case.status,
                case.code,
                "getTranscriptionSession_${case.suffix}",
                "전사 세션 조회",
                "전사 세션의 현재 상태와 종료 정보를 조회한다. READY는 아직 연결 전이므로 startedAt·endedAt·endReason이 모두 null이다.",
                pathParameters = listOf(sessionIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `현재 전사 세션 조회의 찾을 수 없음 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
            ErrorCase(ProjectNotFoundException(), 404, "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            ErrorCase(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )

        cases.forEach { case ->
            every { getCurrentService(any(), any()) } throws case.exception
            performGetCurrent().andDocumentError(
                case.status,
                case.code,
                "getCurrentTranscriptionSession_${case.suffix}",
                "현재 전사 세션 조회",
                "노트의 현재 전사 세션(만료되지 않은 READY 또는 ACTIVE)을 조회한다. READY의 startedAt은 null이고, 현재 세션이 없으면 data가 null이다.",
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    private fun performStart(body: String? = null): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/transcription-sessions", DocsFixtures.NOTE_ID)
            .accept(MediaType.APPLICATION_JSON)
            .apply { body?.let { contentType(MediaType.APPLICATION_JSON).content(it) } },
    )

    private fun performGet(): ResultActions = mockMvc.perform(
        get("/v1/transcription-sessions/{sessionId}", DocsFixtures.SESSION_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun performGetCurrent(): ResultActions = mockMvc.perform(
        get("/v1/notes/{noteId}/transcription-sessions/current", DocsFixtures.NOTE_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String? = null,
        pathParameters: List<ParameterDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = transcriptionResource(
                    summary,
                    description,
                    requestSchema,
                    "AppErrorResponse",
                ),
                snippets = buildList<Snippet> {
                    if (pathParameters.isNotEmpty()) add(pathParameters(*pathParameters.toTypedArray()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun transcriptionResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Transcription")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun sessionResponseFields(prefix: String, nullTimestamps: Boolean): List<FieldDescriptor> = listOf(
        tsidField("$prefix.sessionId", "전사 세션의 13자리 TSID", DocsFixtures.SESSION_ID),
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix.status")
            .description("전사 세션 상태")
            .docsField(
                JsonFieldType.STRING,
                example = if (nullTimestamps) "READY" else "COMPLETED",
                enumValues = TranscriptionSessionStatus.entries.map { it.name },
            ),
        instantField("$prefix.readyExpiresAt", "전사 연결 대기 만료 시각"),
        if (nullTimestamps) {
            nullableNullField(
                "$prefix.startedAt",
                "전사 시작 시각 (READY면 null)",
                format = "date-time",
                example = DocsFixtures.OCCURRED_AT.toString(),
            )
        } else {
            instantField("$prefix.startedAt", "전사 시작 시각 (READY면 null)", nullable = true)
        },
        if (nullTimestamps) {
            nullableNullField(
                "$prefix.endedAt",
                "전사 종료 시각 (READY면 null)",
                format = "date-time",
                example = DocsFixtures.OCCURRED_AT.toString(),
            )
        } else {
            instantField("$prefix.endedAt", "전사 종료 시각 (READY면 null)", nullable = true)
        },
        if (nullTimestamps) {
            nullableNullField(
                "$prefix.endReason",
                "전사 종료 사유 (READY면 null)",
                enumValues = endReasonValues(),
                example = "CLIENT_DISCONNECTED",
            )
        } else {
            fieldWithPath("$prefix.endReason")
                .description("전사 종료 사유 (READY면 null)")
                .docsField(
                    JsonFieldType.STRING,
                    nullable = true,
                    example = "CLIENT_DISCONNECTED",
                    enumValues = endReasonValues(),
                )
        },
    )

    private fun currentSessionResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.sessionId", "전사 세션의 13자리 TSID", DocsFixtures.SESSION_ID),
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix.status")
            .description("현재 전사 세션 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "READY",
                enumValues = listOf("READY", "ACTIVE"),
            ),
        instantField("$prefix.readyExpiresAt", "전사 연결 대기 만료 시각"),
        nullableNullField(
            "$prefix.startedAt",
            "전사 시작 시각 (READY면 null)",
            format = "date-time",
            example = DocsFixtures.OCCURRED_AT.toString(),
        ),
    )

    // 이 응답에서는 항상 null이지만 schema의 example은 "값이 있을 때의 모양"을 뜻한다.
    // 비워두면 클라이언트 mock 생성기가 난수를 채운다.
    private fun nullableNullField(
        path: String,
        description: String,
        format: String? = null,
        enumValues: List<String> = emptyList(),
        example: Any? = null,
    ): FieldDescriptor = fieldWithPath(path)
        .description(description)
        .docsField(
            JsonFieldType.NULL,
            nullable = true,
            format = format,
            enumValues = enumValues,
            example = example,
        )

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun sessionIdParameter() = tsidParameter(
        "sessionId",
        "전사 세션의 13자리 TSID",
        DocsFixtures.SESSION_ID,
    )

    private fun endReasonValues() = TranscriptionSessionEndReason.entries.map { it.name }

    private fun startCommand(clientInstanceId: String? = null) = StartTranscriptionSessionCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        clientInstanceId,
    )

    private fun readySessionResult() = TranscriptionSessionResult(
        DocsFixtures.SESSION_ID,
        DocsFixtures.NOTE_ID,
        TranscriptionSessionStatus.READY,
        DocsFixtures.OCCURRED_AT,
        null,
        null,
        null,
    )

    private fun completedSessionResult() = TranscriptionSessionResult(
        DocsFixtures.SESSION_ID,
        DocsFixtures.NOTE_ID,
        TranscriptionSessionStatus.COMPLETED,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        TranscriptionSessionEndReason.CLIENT_DISCONNECTED,
    )

    private data class ErrorCase(
        val exception: RuntimeException,
        val status: Int,
        val code: String,
        val suffix: String,
    )

    private companion object {
        const val CLIENT_INSTANCE_ID = "c1d2e3f4-5a6b-4c7d-8e9f-0a1b2c3d4e5f"

        /** 같은 operation 의 스니펫은 설명이 같아야 합쳐진다(`normalizeOpenApi3`). 응답 갈래를 여기 한 번에 적는다. */
        const val START_DESCRIPTION =
            "노트에 실시간 전사 세션을 READY로 생성한다(201). READY는 아직 연결 전이므로 startedAt·endedAt·endReason이 모두 null이다. " +
                "본문은 선택이다. `clientInstanceId` 는 시작을 누른 탭의 표시(STOMP connect 헤더와 같은 값, 최대 64자)다. " +
                "같은 사용자의 READY 세션이 이미 열려 있으면 새로 만들지 않고 그 세션을 200으로 돌려준다. " +
                "같은 사용자의 ACTIVE 세션은 그 탭(`clientInstanceId`)이 연 것이거나 리스가 식었으면 봉인해 닫고 새로 만들고(201), " +
                "다른 탭이 리스를 쥐고 있으면 409 ACTIVE_TRANSCRIPTION_SESSION 이다. " +
                "다른 사용자의 세션이 열려 있으면 409 ACTIVE_TRANSCRIPTION_SESSION, 그 기기의 리스가 식어 워치독을 기다리는 중이면 " +
                "409 RECORDER_DISCONNECTED 다. 끊긴 녹음을 잇는 길은 STOMP 부착이다."
    }
}
