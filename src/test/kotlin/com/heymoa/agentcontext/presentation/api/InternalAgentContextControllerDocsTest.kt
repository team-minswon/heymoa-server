package com.heymoa.agentcontext.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentcontext.application.GetInternalNoteContextService
import com.heymoa.agentcontext.application.GetInternalWorkspaceNotesService
import com.heymoa.agentcontext.application.InternalApiAccessHandler
import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.agentcontext.application.exception.InternalApiUnauthorizedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(InternalAgentContextController::class)
class InternalAgentContextControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var internalApiAccessHandler: InternalApiAccessHandler

    @MockkBean
    private lateinit var getInternalWorkspaceNotesService: GetInternalWorkspaceNotesService

    @MockkBean
    private lateinit var getInternalNoteContextService: GetInternalNoteContextService

    @Test
    fun `워크스페이스 노트 목록을 반환한다`() {
        every { internalApiAccessHandler.requireInternalCaller(INTERNAL_TOKEN) } just Runs
        every { getInternalWorkspaceNotesService(DocsFixtures.WORKSPACE_ID) } returns listOf(
            InternalWorkspaceNoteProjection(
                noteId = DocsFixtures.NOTE_ID,
                title = "7월 3주차 스프린트 회의",
                meetingStatus = MeetingStatus.ENDED,
                createdAt = Instant.parse("2026-07-22T00:00:00Z"),
                hasAnalysis = true,
            ),
        )

        mockMvc.perform(
            get("/internal/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andDo(
                document(
                    identifier = "getInternalWorkspaceNotes_Success",
                    resourceDetails = internalResource(
                        "AI 내부 — 워크스페이스 노트 목록",
                        "heymoa-ai의 agentic 검색 인덱스용 노트 목록. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "InternalWorkspaceNotesResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID)),
                        requestHeaders(
                            headerWithName(TOKEN_HEADER).description("내부 API 공유 시크릿 — heymoa-ai만 보유"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.notes[].noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.notes[].title").description("노트 제목")
                                    .docsField(JsonFieldType.STRING, example = "7월 3주차 스프린트 회의"),
                                fieldWithPath("data.notes[].meetingStatus").description("회의 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "ENDED",
                                        enumValues = MeetingStatus.entries.map { it.name },
                                    ),
                                fieldWithPath("data.notes[].createdAt").description("노트 생성 시각")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        format = "date-time",
                                        example = "2026-07-22T00:00:00Z",
                                    ),
                                fieldWithPath("data.notes[].hasAnalysis")
                                    .description("성공한 분석(요약) 존재 여부 — 깊이 읽을 노트 선별용")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getInternalWorkspaceNotesService(DocsFixtures.WORKSPACE_ID) }
    }

    @Test
    fun `노트 컨텍스트를 반환한다`() {
        every { internalApiAccessHandler.requireInternalCaller(INTERNAL_TOKEN) } just Runs
        every { getInternalNoteContextService(DocsFixtures.NOTE_ID) } returns InternalNoteContextResult(
            noteId = DocsFixtures.NOTE_ID,
            title = "7월 3주차 스프린트 회의",
            meetingStatus = MeetingStatus.ENDED,
            transcript = listOf(InternalNoteContextResult.TranscriptLine("이번 주 배포 이슈부터 볼게요", 0)),
            analysis = InternalNoteContextResult.AnalysisSummary("배포 이슈 논의…", "- APP-123 수정…", "- 릴리즈 주기…"),
        )

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.transcript[0].startMs").value(0))
            .andDo(
                document(
                    identifier = "getInternalNoteContext_Success",
                    resourceDetails = internalResource(
                        "AI 내부 — 노트 컨텍스트",
                        "scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회. heymoa-ai가 메시지 처리 시 당겨간다. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "InternalNoteContextResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        requestHeaders(
                            headerWithName(TOKEN_HEADER).description("내부 API 공유 시크릿 — heymoa-ai만 보유"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.title").description("노트 제목")
                                    .docsField(JsonFieldType.STRING, example = "7월 3주차 스프린트 회의"),
                                fieldWithPath("data.meetingStatus").description("회의 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "ENDED",
                                        enumValues = MeetingStatus.entries.map { it.name },
                                    ),
                                fieldWithPath("data.transcript[].text").description("확정(final) 전사 본문, 시간순")
                                    .docsField(JsonFieldType.STRING, example = "이번 주 배포 이슈부터 볼게요"),
                                fieldWithPath("data.transcript[].startMs").description("발화 시작 시각 (ms)")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", example = 0),
                                fieldWithPath("data.analysis").optional()
                                    .description("요약 3종 — 성공한 분석이 없으면 null")
                                    .docsField(JsonFieldType.OBJECT, nullable = true, contractRequired = true),
                                fieldWithPath("data.analysis.overview").optional().description("회의 개요 (markdown)")
                                    .docsField(JsonFieldType.STRING, contractRequired = true, example = "배포 이슈 논의…"),
                                fieldWithPath("data.analysis.actionItems").optional()
                                    .description("action item 목록 (markdown)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        contractRequired = true,
                                        example = "- APP-123 수정…",
                                    ),
                                fieldWithPath("data.analysis.insights").optional().description("insight 목록 (markdown)")
                                    .docsField(JsonFieldType.STRING, contractRequired = true, example = "- 릴리즈 주기…"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getInternalNoteContextService(DocsFixtures.NOTE_ID) }
    }

    @Test
    fun `없는 노트의 컨텍스트 조회는 404를 응답한다`() {
        every { internalApiAccessHandler.requireInternalCaller(INTERNAL_TOKEN) } just Runs
        every { getInternalNoteContextService(any()) } throws NoteNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getInternalNoteContext_NoteNotFoundException",
                    resourceDetails = internalResource(
                        "AI 내부 — 노트 컨텍스트",
                        "scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회. heymoa-ai가 메시지 처리 시 당겨간다. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `워크스페이스 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            get("/internal/v1/workspaces/{workspaceId}/notes", "short").accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getInternalWorkspaceNotes_BadRequest",
                    resourceDetails = internalResource(
                        "AI 내부 — 워크스페이스 노트 목록",
                        "heymoa-ai의 agentic 검색 인덱스용 노트 목록. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getInternalWorkspaceNotesService(any()) }
    }

    @Test
    fun `노트 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context", "short").accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getInternalNoteContext_BadRequest",
                    resourceDetails = internalResource(
                        "AI 내부 — 노트 컨텍스트",
                        "scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회. heymoa-ai가 메시지 처리 시 당겨간다. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getInternalNoteContextService(any()) }
    }

    @Test
    fun `내부 토큰이 없거나 틀리면 노트 목록 조회가 401을 응답한다`() {
        every { internalApiAccessHandler.requireInternalCaller(null) } throws InternalApiUnauthorizedException()

        mockMvc.perform(
            get("/internal/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getInternalWorkspaceNotes_Unauthorized",
                    resourceDetails = internalResource(
                        "AI 내부 — 워크스페이스 노트 목록",
                        "heymoa-ai의 agentic 검색 인덱스용 노트 목록. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getInternalWorkspaceNotesService(any()) }
    }

    @Test
    fun `내부 토큰이 없거나 틀리면 노트 컨텍스트 조회가 401을 응답한다`() {
        every { internalApiAccessHandler.requireInternalCaller(null) } throws InternalApiUnauthorizedException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/context", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getInternalNoteContext_Unauthorized",
                    resourceDetails = internalResource(
                        "AI 내부 — 노트 컨텍스트",
                        "scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회. heymoa-ai가 메시지 처리 시 당겨간다. X-Internal-Token 공유 시크릿 필요 (+네트워크 차단은 추가 방어선).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getInternalNoteContextService(any()) }
    }

    private fun internalResource(summary: String, description: String, responseSchema: String) = resourceDetails()
        .tag("InternalAgentContext")
        .summary(summary)
        .description(description)
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "internal-token"
    }
}
