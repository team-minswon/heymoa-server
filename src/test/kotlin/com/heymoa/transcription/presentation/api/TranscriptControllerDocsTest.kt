package com.heymoa.transcription.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(TranscriptController::class)
class TranscriptControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getNoteTranscriptService: GetNoteTranscriptService

    @Test
    @WithMockMember
    fun `노트의 확정 전사 구간을 조회한다`() {
        every {
            getNoteTranscriptService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns listOf(transcriptSegment())

        performGetTranscript()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.segments[0].segmentId").value(DocsFixtures.SEGMENT_ID))
            .andDo(
                document(
                    identifier = "getNoteTranscript_Success",
                    resourceDetails = transcriptResource("TranscriptResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.segments")
                                    .description("시간순 확정 전사 구간 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.segments[].segmentId",
                                    "확정 전사 구간의 13자리 TSID",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                tsidField(
                                    "data.segments[].transcriptionSessionId",
                                    "전사 세션의 13자리 TSID",
                                    DocsFixtures.SESSION_ID,
                                ),
                                fieldWithPath("data.segments[].sequence")
                                    .description("세션 내 구간 순서")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 1,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.segments[].text")
                                    .description("확정 전사 텍스트")
                                    .docsField(JsonFieldType.STRING, example = "안녕하세요."),
                                fieldWithPath("data.segments[].startedAtMs")
                                    .description("오디오 시작 오프셋(ms)")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        example = 0,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.segments[].endedAtMs")
                                    .description("오디오 종료 오프셋(ms)")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        example = 1_200,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(get("/v1/notes/{noteId}/transcript", "short").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getNoteTranscript_BadRequest",
                    resourceDetails = transcriptResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `전사 조회의 찾을 수 없음 예외를 구분해 응답한다`() {
        val cases = listOf(
            Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
            Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )
        cases.forEach { (exception, code, suffix) ->
            every { getNoteTranscriptService(any(), any()) } throws exception
            performGetTranscript().andDocumentNotFound(code, suffix)
        }
    }

    private fun performGetTranscript(): ResultActions = mockMvc.perform(
        get("/v1/notes/{noteId}/transcript", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentNotFound(code: String, suffix: String): ResultActions =
        andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "getNoteTranscript_$suffix",
                    resourceDetails = transcriptResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun transcriptResource(responseSchema: String) = resourceDetails()
        .tag("Transcription")
        .summary("노트 전사 조회")
        .description("노트에 저장된 확정 전사 구간을 시간순으로 조회한다.")
        .responseSchema(Schema(responseSchema))

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun transcriptSegment() = TranscriptSegmentProjection(
        DocsFixtures.SEGMENT_ID,
        DocsFixtures.SESSION_ID,
        1,
        "안녕하세요.",
        0,
        1_200,
    )
}
