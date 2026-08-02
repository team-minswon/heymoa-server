package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(NoteParticipantController::class)
class NoteParticipantControllerDocsTest : AbstractDocsTest() {
    private companion object {
        const val PARTICIPANT_IMAGE = "https://cdn.example.com/avatars/hong.png"
        const val SUMMARY = "노트 참여자 교체"
        const val DESCRIPTION =
            "노트의 참여자를 요청한 목록으로 통째로 교체한다. 부분 추가·삭제가 아니며, 빈 배열이면 참여자를 전원 지운다. " +
                "워크스페이스 멤버만 참여자가 될 수 있고, 회의 상태와 무관하게 언제나 호출할 수 있다."
    }

    @MockkBean
    private lateinit var replaceNoteParticipantsService: ReplaceNoteParticipantsService

    @Test
    @WithMockMember
    fun `참여자를 교체한다`() {
        every { replaceNoteParticipantsService(command()) } returns listOf(participant())

        performReplace()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.participants[0].userId").value(DocsFixtures.MEMBER_ID))
            .andDo(
                document(
                    identifier = "replaceNoteParticipants_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notes")
                        .summary(SUMMARY)
                        .description(DESCRIPTION)
                        .requestSchema(Schema("NoteParticipantsRequest"))
                        .responseSchema(Schema("NoteParticipantListResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(userIdsRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*participantFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { replaceNoteParticipantsService(command()) }
    }

    @Test
    @WithMockMember
    fun `워크스페이스 멤버가 아닌 참여자는 등록할 수 없다`() {
        every { replaceNoteParticipantsService(any()) } throws NotWorkspaceMemberException()

        performReplace().andDocumentError(400, "NOT_WORKSPACE_MEMBER", "NotWorkspaceMemberException")
    }

    @Test
    @WithMockMember
    fun `상한을 넘긴 참여자 목록은 서비스에 닿기 전에 거절한다`() {
        val tooMany = List(201) { DocsFixtures.MEMBER_ID }

        performReplace(objectMapper.writeValueAsString(mapOf("userIds" to tooMany)))
            .andDocumentError(400, "BAD_REQUEST", "BadRequest")

        verify(exactly = 0) { replaceNoteParticipantsService(any()) }
    }

    @Test
    @WithMockMember
    fun `참여자 교체의 찾을 수 없음 예외를 구분해 응답한다`() {
        listOf(
            Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        ).forEach { (exception, code, suffix) ->
            every { replaceNoteParticipantsService(any()) } throws exception

            performReplace().andDocumentError(404, code, suffix)
        }
    }

    private fun performReplace(body: String = validRequest()): ResultActions = mockMvc.perform(
        put("/v1/notes/{noteId}/participants", DocsFixtures.NOTE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun ResultActions.andDocumentError(status: Int, code: String, suffix: String): ResultActions =
        andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "replaceNoteParticipants_$suffix",
                    resourceDetails = resourceDetails()
                        .tag("Notes")
                        .summary(SUMMARY)
                        .description(DESCRIPTION)
                        .requestSchema(Schema("NoteParticipantsRequest"))
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(userIdsRequestField()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun validRequest(): String =
        objectMapper.writeValueAsString(mapOf("userIds" to listOf(DocsFixtures.MEMBER_ID)))

    private fun command() = ReplaceNoteParticipantsCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        listOf(DocsFixtures.MEMBER_ID),
    )

    private fun participant() = NoteParticipantInfo(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.MEMBER_NAME,
        DocsFixtures.MEMBER_EMAIL,
        PARTICIPANT_IMAGE,
    )

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    // 요소 타입(TSID string)과 `maxItems`를 계약에 못 박지 못한다 — REST Docs가 스칼라 배열의
    // 요소 경로(`userIds[]`)를 배열 자체로 해석해 거절하고, docs 지원 코드에 배열 요소·크기
    // 속성이 아예 없다. 문자열용 `maxLength`를 배열에 붙이면 JSON Schema에서 의미가 없으므로
    // 거짓을 적느니 비워 둔다. 지원 코드 보강은 APP-342.
    private fun userIdsRequestField(): FieldDescriptor = fieldWithPath("userIds")
        .description("참여자로 남길 유저의 13자리 TSID 목록(최대 200개). 이 목록이 곧 최종 상태이며 여기 없는 참여자는 지워진다")
        .docsField(JsonFieldType.ARRAY)

    private fun participantFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.participants")
            .description("교체 후의 참여자 목록. 이름 오름차순이다")
            .docsField(JsonFieldType.ARRAY),
        tsidField("data.participants[].userId", "참여자의 13자리 TSID", DocsFixtures.MEMBER_ID),
        fieldWithPath("data.participants[].name")
            .description("참여자 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("data.participants[].email")
            .description("참여자 이메일")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_EMAIL),
        fieldWithPath("data.participants[].image")
            .description("참여자 프로필 이미지 URL (없으면 null)")
            .docsField(JsonFieldType.STRING, nullable = true, example = PARTICIPANT_IMAGE),
    )
}
