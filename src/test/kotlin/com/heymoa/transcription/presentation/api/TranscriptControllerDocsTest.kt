package com.heymoa.transcription.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.transcription.domain.AudioGaps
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
import java.time.Instant

@WebMvcTest(TranscriptController::class)
class TranscriptControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getNoteTranscriptService: GetNoteTranscriptService

    @Test
    @WithMockMember
    fun `노트의 확정 전사 구간을 조회한다`() {
        every {
            getNoteTranscriptService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID)
        } returns noteTranscript()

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
                                fieldWithPath("data.recording")
                                    .description("회의 축의 원점과 봉인 상태")
                                    .docsField(JsonFieldType.OBJECT),
                                fieldWithPath("data.recording.startedAt")
                                    .description("회의 축의 원점이 되는 실제 시각")
                                    .docsField(JsonFieldType.STRING, format = "date-time"),
                                fieldWithPath("data.recording.seal")
                                    .description("봉인 판정. OPEN 은 오류가 아니라 아직 판정 전이다")
                                    .docsField(JsonFieldType.STRING, example = "COMPLETE"),
                                fieldWithPath("data.recording.durationMs")
                                    .description("회의 축 길이. OPEN 이면 지금까지")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 1_820_000,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.recording.audioRetained")
                                    .description("false 면 소리가 남지 않아 화자 분리를 못 한다")
                                    .docsField(JsonFieldType.BOOLEAN),
                                fieldWithPath("data.diarization")
                                    .description("화자 분리 진행 상태와 화자 목록")
                                    .docsField(JsonFieldType.OBJECT),
                                fieldWithPath("data.diarization.status")
                                    .description("화자 분리 진행 상태")
                                    .docsField(JsonFieldType.STRING, example = "NOT_REQUESTED"),
                                fieldWithPath("data.diarization.speakers")
                                    .description("MAPPED 이전에는 빈 배열")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.segments")
                                    .description("회의 축 오름차순. 한 행이 발화 하나다")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.segments[].segmentId",
                                    "확정 전사 구간의 13자리 TSID",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath("data.segments[].sequence")
                                    .description("노트 내 구간 순서")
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
                                    .description("회의 시작 기준 첫 토큰 밀리초")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 0,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.segments[].endedAtMs")
                                    .description("회의 시작 기준 마지막 토큰 밀리초")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 1_200,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.segments[].speakerLabel")
                                    .description("겹침이 0이면 null")
                                    .docsField(JsonFieldType.STRING, optional = true, example = "A"),
                                fieldWithPath("data.gaps")
                                    .description("소리가 빈 구간. 겹칠 수 있고 셋 다 유도값이다")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.gaps[].gapId")
                                    .description("유도한 구간에서 결정적으로 만든다. TSID 가 아니다")
                                    .docsField(JsonFieldType.STRING, example = "p-0HZX2K7M9Q4AB-612000"),
                                fieldWithPath("data.gaps[].kind")
                                    .description("PAUSE 는 회의 축에서 점이라 두 좌표가 같다")
                                    .docsField(JsonFieldType.STRING, example = "PAUSE"),
                                fieldWithPath("data.gaps[].startedAtMs")
                                    .description("회의 축 시작")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 612_000,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.gaps[].endedAtMs")
                                    .description("진행 중이면 지금까지 확인된 끝")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = 612_000,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                fieldWithPath("data.gaps[].startedAt")
                                    .description("벽시계 시작")
                                    .docsField(JsonFieldType.STRING, format = "date-time"),
                                fieldWithPath("data.gaps[].endedAt")
                                    .description("진행 중이면 null")
                                    .docsField(JsonFieldType.STRING, optional = true, format = "date-time"),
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

    private fun noteTranscript() = NoteTranscript(
        recording = NoteTranscript.Recording(
            startedAt = Instant.parse("2026-08-18T10:00:00Z"),
            seal = RecordingSeal.COMPLETE,
            durationMs = 1_820_000,
            audioRetained = true,
        ),
        diarization = NoteTranscript.Diarization.NOT_REQUESTED,
        segments = listOf(
            TranscriptSegmentProjection(
                DocsFixtures.SEGMENT_ID,
                DocsFixtures.SESSION_ID,
                1,
                "안녕하세요.",
                0,
                1_200,
                null,
            ),
        ),
        gaps = listOf(
            AudioGaps.Gap(
                gapId = "p-${DocsFixtures.SESSION_ID}-612000",
                kind = AudioGaps.Kind.PAUSE,
                startedAtMs = 612_000,
                endedAtMs = 612_000,
                startedAt = Instant.parse("2026-08-18T10:10:12Z"),
                endedAt = Instant.parse("2026-08-18T10:19:41Z"),
            ),
        ),
    )
}
