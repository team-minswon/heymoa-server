package com.heymoa.diarization.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.exception.NotNoteParticipantException
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.dto.NoteTranscript
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(SpeakerController::class)
class SpeakerControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var assignNoteSpeakerService: AssignNoteSpeakerService

    @Test
    @WithMockMember
    fun `화자에 참석자를 연결한다`() {
        every {
            assignNoteSpeakerService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, LABEL, DocsFixtures.MEMBER_ID)
        } returns diarization()

        assign("""{"userId":"${DocsFixtures.MEMBER_ID}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.speakers[0].assignedUserId").value(DocsFixtures.MEMBER_ID))
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_Success",
                    resourceDetails = speakerResource("SpeakerListResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), labelParameter()),
                        requestFields(userIdField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.speakers")
                                    .description("갱신된 화자 목록 **전체**. 한 명을 연결하면 다른 화자에게서 그 사람이 떨어진다")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.speakers[].label")
                                    .description("정규화된 화자 라벨")
                                    .docsField(JsonFieldType.STRING, example = LABEL),
                                fieldWithPath("data.speakers[].speakingMs")
                                    .description("이 화자의 turn 길이 합")
                                    .docsField(JsonFieldType.NUMBER, example = 940000, format = "int64", minimum = 0),
                                fieldWithPath("data.speakers[].segmentCount")
                                    .description("이 화자가 붙은 발화 수")
                                    .docsField(JsonFieldType.NUMBER, example = 128, format = "int32", minimum = 0),
                                tsidField(
                                    "data.speakers[].representativeSegmentId",
                                    "가장 긴 발화. 목소리를 기억 못 해도 말투로 짚을 수 있다",
                                    DocsFixtures.SEGMENT_ID,
                                ),
                                fieldWithPath("data.speakers[].assignedUserId")
                                    .description("연결된 참석자의 userId. 저장은 participant_id 지만 계약은 userId 로 말한다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = DocsFixtures.MEMBER_ID,
                                    ),
                                fieldWithPath("data.speakers[].assignedName")
                                    .description("연결된 참석자 이름")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = DocsFixtures.MEMBER_NAME,
                                    ),
                                fieldWithPath("data.speakers[].confirmed")
                                    .description("사람이 답했나. null + confirmed 는 「참석자 중에 없다」로 확정한 것이다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `참석자 아님으로 확정한다`() {
        // **`null` 은 「모르겠다」가 아니다.** 미결정은 이 API 를 아직 안 부른 상태로 표현된다
        every {
            assignNoteSpeakerService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, LABEL, null)
        } returns diarization(assigned = false)

        assign("""{"userId":null}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.speakers[0].assignedUserId").doesNotExist())
    }

    @Test
    @WithMockMember
    fun `참석자가 아니면 화자를 확인할 수 없다`() {
        every { assignNoteSpeakerService(any(), any(), any(), any()) } throws NotNoteParticipantException()

        assign("""{"userId":"${DocsFixtures.MEMBER_ID}"}""")
            .andExpect(status().isForbidden)
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_Forbidden",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `없는 화자 라벨은 찾을 수 없다`() {
        every { assignNoteSpeakerService(any(), any(), any(), any()) } throws SpeakerLabelNotFoundException()

        assign("""{"userId":null}""")
            .andExpect(status().isNotFound)
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_SpeakerLabelNotFoundException",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `이 회의의 참석자가 아닌 사람은 연결할 수 없다`() {
        // 403 과 가르는 이유는 **사용자가 할 일이 다르기 때문**이다
        every { assignNoteSpeakerService(any(), any(), any(), any()) } throws ParticipantNotInNoteException()

        assign("""{"userId":"${DocsFixtures.OTHER_MEMBER_ID}"}""")
            .andExpect(status().isUnprocessableEntity)
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_ParticipantNotInNoteException",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    private fun assign(body: String): ResultActions = mockMvc.perform(
        put("/v1/notes/{noteId}/speakers/{label}", DocsFixtures.NOTE_ID, LABEL)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun speakerResource(schema: String) = resourceDetails()
        .tag("Transcription")
        .summary("화자에 참석자를 연결하거나 「참석자 아님」으로 확정")
        .description(
            "화자 연결은 노트의 속성이 아니라 화자 라벨의 속성이고 권한도 다르다 — " +
                "노트 수정은 멤버가 하지만 화자 연결은 참석자만 한다. " +
                "응답은 갱신된 화자 목록 전체다.",
        )
        // 요청 스키마에 이름을 준다. 안 주면 생성기가 경로 해시로 이름을 지어
        // (`v1-notes-noteId-speakers-label-647408416`) 계약을 읽는 쪽이 그 이름으로 타입을 만든다.
        .requestSchema(Schema("AssignSpeakerRequest"))
        .responseSchema(Schema(schema))

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun labelParameter() = parameterWithName("label")
        .description("정규화된 화자 라벨")
        .docsParameter(example = LABEL, pattern = "^[A-Z0-9]{1,8}$")

    private fun userIdField() = fieldWithPath("userId")
        .description("연결할 참석자의 userId. null 은 「모르겠다」가 아니라 「참석자 중에 없다」로 확정한 것이다")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            nullable = true,
            contractRequired = true,
            example = DocsFixtures.MEMBER_ID,
        )

    private fun diarization(assigned: Boolean = true) = NoteTranscript.Diarization(
        NoteTranscript.Diarization.Status.MAPPED,
        listOf(
            NoteTranscript.Diarization.Speaker(
                label = LABEL,
                speakingMs = 940_000,
                segmentCount = 128,
                representativeSegmentId = DocsFixtures.SEGMENT_ID,
                assignedUserId = if (assigned) DocsFixtures.MEMBER_ID else null,
                assignedName = if (assigned) DocsFixtures.MEMBER_NAME else null,
                confirmed = true,
            ),
        ),
    )

    private companion object {
        const val LABEL = "A"
    }
}
