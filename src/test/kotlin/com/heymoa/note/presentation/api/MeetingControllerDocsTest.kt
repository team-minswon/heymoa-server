package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.PauseMeetingService
import com.heymoa.note.application.ResumeMeetingService
import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.application.exception.MeetingNotPausedException
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(MeetingController::class)
class MeetingControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var pauseMeetingService: PauseMeetingService

    @MockkBean
    private lateinit var resumeMeetingService: ResumeMeetingService

    @Test
    @WithMockMember
    fun `회의를 중지한다`() {
        every { pauseMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns MeetingStatus.PAUSED

        performPause()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.meetingStatus").value("PAUSED"))
            .andDo(
                document(
                    identifier = "pauseMeeting_Success",
                    resourceDetails = meetingResource(
                        "회의 중지",
                        pauseDescription(),
                        responseSchema = "MeetingStatusResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *meetingStatusResponseFields("data", "PAUSED").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { pauseMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `회의 중지의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(NotMeetingStarterException(), 403, "NOT_MEETING_STARTER", "NotMeetingStarterException"),
            ErrorCase(
                MeetingNotInProgressException(),
                409,
                "MEETING_NOT_IN_PROGRESS",
                "MeetingNotInProgressException",
            ),
            ErrorCase(
                ActiveTranscriptionSessionException(),
                409,
                "ACTIVE_TRANSCRIPTION_SESSION",
                "ActiveTranscriptionSessionException",
            ),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
        )

        cases.forEach { case ->
            every { pauseMeetingService(any(), any()) } throws case.exception
            performPause().andDocumentError(
                case.status,
                case.code,
                "pauseMeeting_${case.suffix}",
                "회의 중지",
                pauseDescription(),
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `회의 중지 경로 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post("/v1/notes/{noteId}/meeting-pause", "short").accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "pauseMeeting_BadRequest",
            "회의 중지",
            pauseDescription(),
            pathParameters = listOf(noteIdParameter()),
        )
    }

    @Test
    @WithMockMember
    fun `회의를 재개한다`() {
        every { resumeMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns MeetingStatus.IN_PROGRESS

        performResume()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.meetingStatus").value("IN_PROGRESS"))
            .andDo(
                document(
                    identifier = "resumeMeeting_Success",
                    resourceDetails = meetingResource(
                        "회의 재개",
                        resumeDescription(),
                        responseSchema = "MeetingStatusResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *meetingStatusResponseFields("data", "IN_PROGRESS").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { resumeMeetingService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `회의 재개의 핵심 예외를 구분해 응답한다`() {
        val cases = listOf(
            ErrorCase(NotMeetingStarterException(), 403, "NOT_MEETING_STARTER", "NotMeetingStarterException"),
            ErrorCase(MeetingNotPausedException(), 409, "MEETING_NOT_PAUSED", "MeetingNotPausedException"),
            ErrorCase(NoteNotFoundException(), 404, "NOTE_NOT_FOUND", "NoteNotFoundException"),
        )

        cases.forEach { case ->
            every { resumeMeetingService(any(), any()) } throws case.exception
            performResume().andDocumentError(
                case.status,
                case.code,
                "resumeMeeting_${case.suffix}",
                "회의 재개",
                resumeDescription(),
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `회의 재개 경로 식별자가 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post("/v1/notes/{noteId}/meeting-resume", "short").accept(MediaType.APPLICATION_JSON),
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "resumeMeeting_BadRequest",
            "회의 재개",
            resumeDescription(),
            pathParameters = listOf(noteIdParameter()),
        )
    }

    private fun performPause(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/meeting-pause", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun performResume(): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/meeting-resume", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        pathParameters: List<ParameterDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = meetingResource(summary, description, responseSchema = "AppErrorResponse"),
                snippets = arrayOf(
                    pathParameters(*pathParameters.toTypedArray()),
                    responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                ),
            ),
        )

    private fun meetingResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Meeting")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun pauseDescription() = "회의를 중지한다(PAUSED). 회의 시작자만 가능하고 진행 중인 전사 세션이 있으면 409를 응답한다."

    private fun resumeDescription() = "중지된 회의를 재개한다(IN_PROGRESS). 회의 시작자만 가능하다."

    private fun meetingStatusResponseFields(prefix: String, example: String) = listOf(
        fieldWithPath("$prefix.meetingStatus")
            .description("회의 상태")
            .docsField(
                JsonFieldType.STRING,
                example = example,
                enumValues = MeetingStatus.entries.map { it.name },
            ),
    )

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private data class ErrorCase(val exception: RuntimeException, val status: Int, val code: String, val suffix: String)
}
