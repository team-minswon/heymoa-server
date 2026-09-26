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
import com.heymoa.transcription.application.GetTranscriptSegmentsAfterService
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptGaps
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(TranscriptController::class)
class TranscriptControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getNoteTranscriptService: GetNoteTranscriptService

    @MockkBean
    private lateinit var getSegmentsAfter: GetTranscriptSegmentsAfterService

    /**
     * 3초 폴링이 매번 전사 전체를 다시 읽고 있었다. 덧붙은 것만 읽으면 세션·오디오 오브젝트·
     * 화자 목록·공백 유도가 같이 빠져 **쿼리 여섯이 준다.**
     */
    @Test
    @WithMockMember
    fun `커서 뒤에 새로 붙은 전사 구간만 조회한다`() {
        every {
            getSegmentsAfter(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, 1_200, 3)
        } returns noteTranscript().segments

        mockMvc.perform(
            get("/v1/notes/{noteId}/transcript/segments", DocsFixtures.NOTE_ID)
                .param("afterStartedAtMs", "1200")
                .param("afterSequence", "3")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.segments[0].segmentId").value(DocsFixtures.SEGMENT_ID))
            .andDo(
                document(
                    identifier = "getTranscriptSegmentsAfter_Success",
                    resourceDetails = resourceDetails()
                        .tag("Transcription")
                        .summary("전사 구간 증분 조회")
                        .description(
                            "커서 뒤에 새로 붙은 발화만 조회한다. 커서는 (startedAtMs, sequence) 복합이고 " +
                                "정렬 축과 같다. 덧붙기 전용이라 이미 내려간 발화의 화자 지정 변경은 " +
                                "이 경로로 보이지 않는다 — 그 수렴은 전체 조회가 맡는다.",
                        )
                        .responseSchema(Schema("TranscriptSegmentListResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        queryParameters(
                            parameterWithName("afterStartedAtMs")
                                .description("이 회의 축 밀리초보다 뒤. 마지막으로 받은 발화의 값을 그대로 보낸다"),
                            parameterWithName("afterSequence")
                                .description("같은 밀리초 안에서 이 순서보다 뒤. 단독으로는 회의 축 순서와 어긋난다"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.segments")
                                    .description("회의 축 오름차순. 전체 조회의 segments[] 와 같은 모양이다")
                                    .docsField(JsonFieldType.ARRAY),
                                *segmentFields("data.segments[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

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
                                    .description("MAPPED 이전에는 빈 배열. 말한 양 내림차순")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.diarization.speakers[].label")
                                    .description("정규화된 화자 라벨")
                                    .docsField(JsonFieldType.STRING, example = "A"),
                                fieldWithPath("data.diarization.speakers[].speakingMs")
                                    .description("이 화자의 turn 길이 합")
                                    .docsField(JsonFieldType.NUMBER, example = 940000, format = "int64", minimum = 0),
                                fieldWithPath("data.diarization.speakers[].segmentCount")
                                    .description("이 화자가 붙은 발화 수")
                                    .docsField(JsonFieldType.NUMBER, example = 128, format = "int32", minimum = 0),
                                tsidField(
                                    "data.diarization.speakers[].representativeSegmentId",
                                    "가장 긴 발화. 목소리를 기억 못 해도 말투로 짚을 수 있다",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                tsidField(
                                    "data.diarization.speakers[].assignedParticipantId",
                                    "연결된 참여 기록. 계정 여부와 상관없이 붙은 사람을 가리킨다. null + confirmed 는 「참석자 중에 없다」",
                                    DocsFixtures.PARTICIPANT_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                fieldWithPath("data.diarization.speakers[].assignedName")
                                    .description("연결된 사람의 이름. 계정 이름이거나 임시 참여자 이름이다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = DocsFixtures.MEMBER_NAME,
                                    ),
                                fieldWithPath("data.diarization.speakers[].confirmed")
                                    .description("사람이 답했나. null + confirmed 는 「참석자 중에 없다」로 확정한 것이다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.segments")
                                    .description("회의 축 오름차순. 한 행이 발화 하나다")
                                    .docsField(JsonFieldType.ARRAY),
                                *segmentFields("data.segments[]").toTypedArray(),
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
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        // **nullable 을 빠뜨리고 있었다.** optional 만으로는
                                        // 「값이 null 일 수 있다」가 계약에 안 실려, 생성된
                                        // 클라이언트 타입이 null 을 거부한다
                                        nullable = true,
                                        contractRequired = true,
                                        format = "date-time",
                                    ),
                                fieldWithPath("data.transcriptGaps")
                                    .description(
                                        "소리는 저장됐는데 받아쓰지 못한 구간. 저장된 발화가 덮는 부분은 뺐고 종류가 달라 겹칠 수 있다. " +
                                            "gaps 와 따로 온다 — gaps 의 공백은 소리 자체가 빈 구간이다",
                                    )
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.transcriptGaps[].gapId")
                                    .description("기록에서 결정적으로 만든다. TSID 가 아니다")
                                    .docsField(JsonFieldType.STRING, example = "tu-0HZX2K7M9Q4AB-2-640000"),
                                fieldWithPath("data.transcriptGaps[].kind")
                                    .description(
                                        "TRIM 은 업체 재연결 때 버린 앞부분, NOT_SENT 는 다시 붙은 뒤 밀려 와 소리로만 저장된 조각, " +
                                            "UNANSWERED 는 버린 업체 연결이 답하지 않은 꼬리다. 화면에서는 모두 「받아쓰지 못했어요」다",
                                    )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "UNANSWERED",
                                        enumValues = TranscriptGap.Kind.entries.map { it.name },
                                    ),
                                fieldWithPath("data.transcriptGaps[].startedAtMs")
                                    .description("회의 축 시작")
                                    .docsField(JsonFieldType.NUMBER, example = 640_000, format = "int64", minimum = 0),
                                fieldWithPath("data.transcriptGaps[].endedAtMs")
                                    .description("회의 축 끝. 시작보다 1초 이상 뒤다")
                                    .docsField(JsonFieldType.NUMBER, example = 652_000, format = "int64", minimum = 0),
                            ).toTypedArray(),
                        ),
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

    /**
     * `GET /transcript` 와 `GET /transcript/segments` 가 **같은 모양**을 낸다. 화면이 두
     * 응답을 한 목록에 이어 붙이므로 다르면 안 맞는다 — 두 벌로 적지 않는다.
     */
    private fun segmentFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField(
            "$prefix.segmentId",
            "확정 전사 구간의 13자리 TSID",
            DocsFixtures.SEGMENT_ID,
        ),
        fieldWithPath("$prefix.sequence")
            .description("노트 내 구간 순서")
            .docsField(
                JsonFieldType.NUMBER,
                example = 1,
                format = "int64",
                minimum = 0,
            ),
        fieldWithPath("$prefix.text")
            .description("확정 전사 텍스트")
            .docsField(JsonFieldType.STRING, example = "안녕하세요."),
        fieldWithPath("$prefix.startedAtMs")
            .description("회의 시작 기준 첫 토큰 밀리초")
            .docsField(
                JsonFieldType.NUMBER,
                example = 0,
                format = "int64",
                minimum = 0,
            ),
        fieldWithPath("$prefix.endedAtMs")
            .description("회의 시작 기준 마지막 토큰 밀리초")
            .docsField(
                JsonFieldType.NUMBER,
                example = 1_200,
                format = "int64",
                minimum = 0,
            ),
        fieldWithPath("$prefix.speakerLabel")
            .description("겹침이 0이면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = "A",
            ),
        tsidField(
            "$prefix.assignedParticipantId",
            "이 발화에만 사람이 붙인 참여 기록. null 이면 speakerLabel 의 지정을 따른다",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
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
        // **빈 배열만 내면 항목 모양이 계약에서 사라진다.** 실제로 web 타입이 string[] 이 됐다
        diarization = NoteTranscript.Diarization(
            NoteTranscript.Diarization.Status.MAPPED,
            listOf(
                NoteTranscript.Diarization.Speaker(
                    label = "A",
                    speakingMs = 940_000,
                    segmentCount = 128,
                    representativeSegmentId = DocsFixtures.SEGMENT_ID,
                    assignedParticipantId = DocsFixtures.PARTICIPANT_ID,
                    assignedName = DocsFixtures.MEMBER_NAME,
                    confirmed = true,
                ),
            ),
        ),
        segments = listOf(
            TranscriptSegmentProjection(
                DocsFixtures.SEGMENT_ID,
                DocsFixtures.SESSION_ID,
                1,
                "안녕하세요.",
                0,
                1_200,
                null,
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
        transcriptGaps = listOf(
            TranscriptGaps.Gap(
                gapId = "tu-${DocsFixtures.SESSION_ID}-2-640000",
                kind = TranscriptGap.Kind.UNANSWERED,
                startedAtMs = 640_000,
                endedAtMs = 652_000,
            ),
        ),
    )
}
