package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignNoteSpeakersService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.application.dto.SegmentSpeaker
import com.heymoa.diarization.application.dto.SpeakerAssignmentCommand
import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.dto.NoteTranscript
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalDiarizationAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var assignNoteSpeaker: AssignNoteSpeakerService

    @Autowired private lateinit var assignNoteSpeakers: AssignNoteSpeakersService

    @Autowired private lateinit var assignSegmentSpeaker: AssignSegmentSpeakerService

    private val note = DocsFixtures.NOTE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val participantBody = """{"participantId":"${DocsFixtures.PARTICIPANT_ID}"}"""
    private val allBody = """{"assignments":[{"label":"$LABEL","participantId":"${DocsFixtures.PARTICIPANT_ID}"}]}"""
    private val allDescription =
        "화자 여럿을 한 번에 연결한다. 공개 경로와 같은 요청이고 본문에 실린 라벨만 바꾼다. 화자 분리가 끝나지 않았으면 거절한다."
    private val labelDescription =
        "화자 라벨 하나에 참석자를 연결하거나 「참석자 아님」으로 확정한다. 공개 경로와 같은 요청이고, 이 라벨에 달린 발화 단위 " +
            "지정을 함께 지운다."
    private val segmentDescription =
        "발화 하나에만 참석자를 연결하거나 개별 지정을 해제한다. 공개 경로와 같은 요청이다."

    @Test
    fun `에이전트가 승인받은 화자 여럿을 한 번에 연결한다`() {
        val assignments =
            listOf(
                SpeakerAssignmentCommand(
                    LABEL,
                    LabelAssignment.To(SpeakerTarget.Participant(DocsFixtures.PARTICIPANT_ID)),
                ),
            )
        every { assignNoteSpeakers(user, note, assignments) } returns diarization()

        performWrite("/internal/v1/notes/{noteId}/speakers", allBody, note)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.target.kind").value("SPEAKERS"))
            .andDo(
                document(
                    identifier = "assignAgentNoteSpeakers_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 화자 여럿 연결",
                        allDescription,
                        "AgentWriteSpeakerListResponse",
                        "AssignSpeakersRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("assignments")
                                .description("라벨별 지정. 비어 있을 수 없고 같은 라벨을 두 번 보낼 수 없다")
                                .docsField(JsonFieldType.ARRAY),
                            fieldWithPath("assignments[].label").description("정규화된 화자 라벨")
                                .docsField(JsonFieldType.STRING, example = LABEL, pattern = LABEL_PATTERN),
                            *targetFields("assignments[].").toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *speakerFields().toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.SPEAKERS, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `화자 분리가 끝나지 않았으면 에이전트가 화자를 연결하지 못한다`() {
        every { assignNoteSpeakers(any(), any(), any()) } throws DiarizationNotMappedException()

        performWrite("/internal/v1/notes/{noteId}/speakers", allBody, note)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("DIARIZATION_NOT_MAPPED"))
            .andDo(
                errorDocument(
                    "assignAgentNoteSpeakers_DiarizationNotMappedException",
                    "에이전트용 화자 여럿 연결",
                    allDescription,
                    "AssignSpeakersRequest",
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 화자 라벨에 참석자를 연결한다`() {
        every {
            assignNoteSpeaker(
                userId = user,
                noteId = note,
                label = LABEL,
                assignment = LabelAssignment.To(SpeakerTarget.Participant(DocsFixtures.PARTICIPANT_ID)),
            )
        } returns diarization()

        performWrite("/internal/v1/notes/{noteId}/speakers/{label}", participantBody, note, LABEL)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.data.speakers[0].assignedParticipantId").value(DocsFixtures.PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "assignAgentNoteSpeaker_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 화자 연결",
                        labelDescription,
                        "AgentWriteSpeakerListResponse",
                        "AssignSpeakerRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), labelParameter()),
                        agentWriteQueryParameters(),
                        requestFields(targetFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *speakerFields().toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.SPEAKERS, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 발화 하나에 참석자를 연결한다`() {
        every {
            assignSegmentSpeaker(
                userId = user,
                noteId = note,
                segmentId = DocsFixtures.SEGMENT_ID,
                target = SpeakerTarget.Participant(DocsFixtures.PARTICIPANT_ID),
            )
        } returns SegmentSpeaker(DocsFixtures.SEGMENT_ID, DocsFixtures.PARTICIPANT_ID)

        performWrite(SEGMENT_PATH, participantBody, note, DocsFixtures.SEGMENT_ID)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.target.kind").value("SEGMENT"))
            .andDo(
                document(
                    identifier = "assignAgentSegmentSpeaker_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 발화 화자 연결",
                        segmentDescription,
                        "AgentWriteSegmentSpeakerResponse",
                        "AssignSegmentSpeakerRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), segmentParameter()),
                        agentWriteQueryParameters(),
                        requestFields(targetFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.data.segmentId", "지정한 발화의 13자리 TSID", DocsFixtures.SEGMENT_ID),
                                tsidField(
                                    "data.data.assignedParticipantId",
                                    "이 발화에만 붙은 참여 기록. null 이면 개별 지정이 없다",
                                    DocsFixtures.PARTICIPANT_ID,
                                    optional = true,
                                    nullable = true,
                                    contractRequired = true,
                                ),
                                *agentWriteFields(AgentWriteTargetKind.SEGMENT, DocsFixtures.SEGMENT_ID).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `없는 발화에는 에이전트가 참석자를 연결하지 못한다`() {
        every { assignSegmentSpeaker(any(), any(), any(), any()) } throws
            TranscriptSegmentNotFoundException()

        performWrite(SEGMENT_PATH, participantBody, note, DocsFixtures.SEGMENT_ID)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("TRANSCRIPT_SEGMENT_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "assignAgentSegmentSpeaker_TranscriptSegmentNotFoundException",
                    "에이전트용 발화 화자 연결",
                    segmentDescription,
                    "AssignSegmentSpeakerRequest",
                    noteParameter(),
                    segmentParameter(),
                ),
            )
    }

    private fun performWrite(template: String, body: String, vararg variables: String): ResultActions = mockMvc.perform(
        put(template, *variables)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun errorDocument(
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String,
        vararg path: ParameterDescriptor,
    ) = document(
        identifier = identifier,
        resourceDetails = agentWriteResource(summary, description, "AppErrorResponse", requestSchema),
        snippets = arrayOf(
            pathParameters(*path),
            agentWriteQueryParameters(),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun noteParameter() = tsidParameter("noteId", "노트의 13자리 TSID", note)

    private fun segmentParameter() = tsidParameter("segmentId", "발화의 13자리 TSID", DocsFixtures.SEGMENT_ID)

    private fun labelParameter() = parameterWithName("label").description("정규화된 화자 라벨")
        .docsParameter(example = LABEL, pattern = LABEL_PATTERN)

    /** 셋 중 하나만 보냅니다. 라벨 지정에서 셋 다 없으면 「참석자 중에 없습니다」, 발화 지정에서는 개별 지정 해제입니다. */
    private fun targetFields(prefix: String = ""): List<FieldDescriptor> = listOf(
        tsidField(
            "${prefix}participantId",
            "연결할 참여 기록의 13자리 TSID",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "${prefix}userId",
            "연결할 계정의 userId. 이 회의의 참여자가 아니면 참여자로 넣고 연결한다",
            user,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "${prefix}guestId",
            "연결할 임시 참여자의 guestId. 이 회의의 참여자가 아니면 참여자로 넣고 연결한다",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
        ),
    )

    private fun speakerFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.data.speakers").description("갱신된 화자 목록 전체").docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.data.speakers[].label").description("정규화된 화자 라벨")
            .docsField(JsonFieldType.STRING, example = LABEL),
        fieldWithPath("data.data.speakers[].speakingMs").description("이 화자의 turn 길이 합")
            .docsField(JsonFieldType.NUMBER, example = 940000, format = "int64", minimum = 0),
        fieldWithPath("data.data.speakers[].segmentCount").description("이 화자가 붙은 발화 수")
            .docsField(JsonFieldType.NUMBER, example = 128, format = "int32", minimum = 0),
        tsidField("data.data.speakers[].representativeSegmentId", "가장 긴 발화", DocsFixtures.SEGMENT_ID),
        tsidField(
            "data.data.speakers[].assignedParticipantId",
            "연결된 참여 기록. null + confirmed 는 「참석자 중에 없다」",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("data.data.speakers[].assignedName").description("연결된 사람의 이름")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_NAME,
            ),
        fieldWithPath("data.data.speakers[].confirmed").description("사람이 답했나")
            .docsField(JsonFieldType.BOOLEAN, example = true),
    )

    private fun diarization() = NoteTranscript.Diarization(
        NoteTranscript.Diarization.Status.MAPPED,
        listOf(
            NoteTranscript.Diarization.Speaker(
                label = LABEL,
                speakingMs = 940_000,
                segmentCount = 128,
                representativeSegmentId = DocsFixtures.SEGMENT_ID,
                assignedParticipantId = DocsFixtures.PARTICIPANT_ID,
                assignedName = DocsFixtures.MEMBER_NAME,
                confirmed = true,
            ),
        ),
    )

    private companion object {
        const val LABEL = "A"
        const val LABEL_PATTERN = "^[A-Z0-9]{1,8}$"
        const val SEGMENT_PATH = "/internal/v1/notes/{noteId}/segments/{segmentId}/speaker"
    }
}
