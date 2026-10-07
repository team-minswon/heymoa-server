package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.ReplaceNoteGuestParticipantsService
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.CreatedNoteGuestParticipant
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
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

class NoteGuestParticipantControllerDocsTest : AbstractDocsTest() {
    private companion object {
        const val PARTICIPANT_IMAGE = "https://cdn.example.com/avatars/hong.png"
        const val CREATE_SUMMARY = "임시 참여자 생성"
        const val CREATE_DESCRIPTION =
            "계정 없는 사람을 이름만으로 만들어 이 회의의 참여자로 넣는다. 만들어진 임시 참여자는 워크스페이스가 소유하므로 " +
                "같은 워크스페이스의 다음 회의에서 다시 고를 수 있다. 이름이 같은 임시 참여자를 여럿 만들 수 있다 - " +
                "동명이인이 정상 입력이라 막지 않는다. 응답은 그 회의의 참여자 전원이다."
        const val REPLACE_SUMMARY = "회의 임시 참여자 교체"
        const val REPLACE_DESCRIPTION =
            "이 회의의 **임시 참여자만** 요청한 목록으로 통째로 교체한다. 빈 배열이면 임시 참여자를 전원 뺀다. " +
                "계정 참여자는 이 요청이 건드리지 않으므로 응답에 그대로 남는다 - 그쪽은 /v1/notes/{noteId}/participants 가 맡는다. " +
                "다른 워크스페이스의 임시 참여자를 넣으려 하면 거절한다. " +
                "expectedGuestIds 를 보내면 그 목록이 지금의 임시 참여자와 같을 때만 바꾸고, 다르면 409 NOTE_PARTICIPANTS_CONFLICT 로 " +
                "거절한다 - 다른 사람이 그 사이 바꾼 것을 덮지 않기 위해서다."
    }

    @Autowired
    private lateinit var createNoteGuestParticipantService: CreateNoteGuestParticipantService

    @Autowired
    private lateinit var replaceNoteGuestParticipantsService: ReplaceNoteGuestParticipantsService

    @Test
    @WithMockMember
    fun `이름으로 임시 참여자를 만들어 회의에 넣는다`() {
        every { createNoteGuestParticipantService(createCommand()) } returns created()

        performCreate()
            .andExpect(status().isCreated)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.participants[1].guestId").value(DocsFixtures.GUEST_ID))
            .andExpect(jsonPath("$.data.participants[1].name").value(DocsFixtures.GUEST_NAME))
            // 계정이 없다는 것이 `userId`·`email`이 비었다는 사실로 드러납니다. `doesNotExist()`를
            // 쓰면 Spring이 null을 「없음」으로 쳐서 계약과 반대인 단언이 통과합니다.
            .andExpect(jsonPath("$.data.participants[1].userId").isEmpty)
            .andExpect(jsonPath("$.data.participants[1].email").isEmpty)
            // **방금 만든 참여 기록을 짚어 준다.** 같은 이름을 막지 않으므로 목록만으로는
            // 어느 것이 방금 만든 것인지 가릴 수 없다
            .andExpect(jsonPath("$.data.participantId").value(DocsFixtures.GUEST_PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "createNoteGuestParticipant_Success",
                    resourceDetails = createResource(Schema("CreatedNoteGuestParticipantResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(displayNameRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *(createdParticipantField() + participantFields()).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { createNoteGuestParticipantService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `빈 이름은 서비스에 닿기 전에 거절한다`() {
        performCreate(createBody(" "))
            .andDocumentCreateError(400, "BAD_REQUEST", "BadRequest")

        verify(exactly = 0) { createNoteGuestParticipantService(any()) }
    }

    @Test
    @WithMockMember
    fun `상한을 넘는 이름은 서비스에 닿기 전에 거절한다`() {
        val tooLong = "가".repeat(WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH + 1)

        performCreate(createBody(tooLong))
            .andDocumentCreateError(400, "BAD_REQUEST", "BadRequest")

        verify(exactly = 0) { createNoteGuestParticipantService(any()) }
    }

    @Test
    @WithMockMember
    fun `임시 참여자 생성의 찾을 수 없음 예외를 구분해 응답한다`() {
        listOf(
            Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        ).forEach { (exception, code, suffix) ->
            every { createNoteGuestParticipantService(any()) } throws exception

            performCreate().andDocumentCreateError(404, code, suffix)
        }
    }

    @Test
    @WithMockMember
    fun `이미 있는 임시 참여자로 전체 교체한다`() {
        every { replaceNoteGuestParticipantsService(replaceCommand()) } returns participants()

        performReplace()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            // **교체가 계정 참여자를 안 건드린다**는 것이 이 엔드포인트의 뜻입니다.
            .andExpect(jsonPath("$.data.participants[0].userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.participants[1].guestId").value(DocsFixtures.GUEST_ID))
            .andDo(
                document(
                    identifier = "replaceNoteGuestParticipants_Success",
                    resourceDetails = replaceResource(Schema("NoteParticipantListResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(guestIdsRequestField(), expectedGuestIdsRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*participantFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { replaceNoteGuestParticipantsService(replaceCommand()) }
    }

    @Test
    @WithMockMember
    fun `다른 워크스페이스의 임시 참여자는 넣을 수 없다`() {
        every { replaceNoteGuestParticipantsService(any()) } throws WorkspaceGuestNotFoundException()

        performReplace().andDocumentReplaceError(404, "WORKSPACE_GUEST_NOT_FOUND", "WorkspaceGuestNotFoundException")
    }

    @Test
    @WithMockMember
    fun `본 임시 참여자 목록이 그 사이 바뀌었으면 충돌로 거절한다`() {
        every { replaceNoteGuestParticipantsService(any()) } throws NoteParticipantsConflictException()

        performReplace().andDocumentReplaceError(
            409,
            "NOTE_PARTICIPANTS_CONFLICT",
            "NoteParticipantsConflictException",
        )
    }

    private fun performCreate(body: String = createBody(DocsFixtures.GUEST_NAME)): ResultActions = mockMvc.perform(
        post("/v1/notes/{noteId}/participants/guests", DocsFixtures.NOTE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun performReplace(body: String = replaceBody()): ResultActions = mockMvc.perform(
        put("/v1/notes/{noteId}/participants/guests", DocsFixtures.NOTE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun ResultActions.andDocumentCreateError(status: Int, code: String, suffix: String): ResultActions =
        andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "createNoteGuestParticipant_$suffix",
                    resourceDetails = createResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(displayNameRequestField()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun ResultActions.andDocumentReplaceError(status: Int, code: String, suffix: String): ResultActions =
        andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "replaceNoteGuestParticipants_$suffix",
                    resourceDetails = replaceResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(guestIdsRequestField(), expectedGuestIdsRequestField()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun createResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Notes")
        .summary(CREATE_SUMMARY)
        .description(CREATE_DESCRIPTION)
        .requestSchema(Schema("NoteGuestParticipantRequest"))
        .responseSchema(responseSchema)

    private fun replaceResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Notes")
        .summary(REPLACE_SUMMARY)
        .description(REPLACE_DESCRIPTION)
        .requestSchema(Schema("NoteGuestParticipantsRequest"))
        .responseSchema(responseSchema)

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun displayNameRequestField(): FieldDescriptor = fieldWithPath("displayName")
        .description("임시 참여자 이름. 앞뒤 공백과 제어문자는 저장 전에 정리된다")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.GUEST_NAME,
            minLength = 1,
            maxLength = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH,
        )

    private fun expectedGuestIdsRequestField(): FieldDescriptor = fieldWithPath("expectedGuestIds")
        .description(
            "이 목록을 만들 때 화면이 본 임시 참여자 식별자 목록(13자리 TSID, 최대 200개). 지금과 다르면 409 로 거절한다. " +
                "생략하면 비교하지 않는다",
        )
        .docsField(JsonFieldType.ARRAY, optional = true, example = listOf(DocsFixtures.GUEST_ID))

    // 요소 타입과 maxItems를 계약에 못 박지 못한다 — REST Docs가 스칼라 배열의 요소 경로를
    // 배열 자체로 해석해 거절한다. NoteParticipantControllerDocsTest의 userIds와 같은 제약이다.
    private fun guestIdsRequestField(): FieldDescriptor = fieldWithPath("guestIds")
        .description("이 회의의 임시 참여자로 둘 임시 참여자 식별자 목록(13자리 TSID). 빈 배열이면 전원 뺀다. 최대 200개")
        .docsField(JsonFieldType.ARRAY, example = listOf(DocsFixtures.GUEST_ID))

    private fun createBody(displayName: String): String =
        objectMapper.writeValueAsString(mapOf("displayName" to displayName))

    private fun replaceBody(): String = objectMapper.writeValueAsString(
        mapOf("guestIds" to listOf(DocsFixtures.GUEST_ID), "expectedGuestIds" to listOf(DocsFixtures.GUEST_ID)),
    )

    private fun createCommand() = CreateNoteGuestParticipantCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        DocsFixtures.GUEST_NAME,
    )

    private fun replaceCommand() = ReplaceNoteGuestParticipantsCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        listOf(DocsFixtures.GUEST_ID),
        expectedGuestIds = listOf(DocsFixtures.GUEST_ID),
    )

    /** 만들기 응답. **방금 만든 참여 기록을 함께 짚어 준다** — 동명이인 때문에 목록만으로는 못 가린다. */
    private fun created() = CreatedNoteGuestParticipant(DocsFixtures.GUEST_PARTICIPANT_ID, participants())

    /** 계정 참여자와 임시 참여자를 함께 둡니다 — 한 배열에 섞이는 것이 이 계약의 요점입니다. */
    private fun participants() = listOf(
        NoteParticipantInfo(
            participantId = DocsFixtures.PARTICIPANT_ID,
            userId = DocsFixtures.MEMBER_ID,
            guestId = null,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
            image = PARTICIPANT_IMAGE,
        ),
        NoteParticipantInfo(
            participantId = DocsFixtures.GUEST_PARTICIPANT_ID,
            userId = null,
            guestId = DocsFixtures.GUEST_ID,
            name = DocsFixtures.GUEST_NAME,
            email = null,
            image = null,
        ),
    )

    /** 만들기 응답에만 있는 값. 교체(PUT)는 만드는 것이 없어 이 필드가 없습니다. */
    private fun createdParticipantField(): List<FieldDescriptor> = listOf(
        tsidField(
            "data.participantId",
            "방금 만든 참여 기록의 13자리 TSID. 같은 이름을 막지 않으므로 목록에서 이름으로 되찾으면 " +
                "동명이인이 섞였을 때 엉뚱한 사람이 골라진다 - 화자를 붙일 때 이 값을 쓴다",
            DocsFixtures.GUEST_PARTICIPANT_ID,
        ),
    )

    /**
     * 계정 참여자와 임시 참여자가 한 배열에 섞이므로 `userId`·`guestId`·`email`·`image`가 원소마다
     * 있고 없고 합니다. REST Docs는 **배열 원소 일부가 null이면 그 경로를 「없다」로 판정**하지만
     * 실제 응답은 키를 빼지 않고 `null`을 내보내므로 계약에서는 required입니다.
     */
    private fun participantFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.participants")
            .description("그 회의의 참여자 전원. 계정 참여자와 임시 참여자가 섞여 이름 오름차순이다")
            .docsField(JsonFieldType.ARRAY),
        tsidField(
            "data.participants[].participantId",
            "참여 기록의 13자리 TSID. 화자 지정이 가리키는 값이다",
            DocsFixtures.PARTICIPANT_ID,
        ),
        tsidField(
            "data.participants[].userId",
            "계정 참여자의 13자리 TSID (임시 참여자면 null)",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        tsidField(
            "data.participants[].guestId",
            "임시 참여자의 13자리 TSID (계정 참여자면 null)",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("data.participants[].name")
            .description("참여자 이름. 계정 이름이거나 임시 참여자 이름이며 항상 있다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("data.participants[].email").optional()
            .description("참여자 이메일 (임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_EMAIL,
            ),
        fieldWithPath("data.participants[].image").optional()
            .description("참여자 프로필 이미지 URL (없거나 임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = PARTICIPANT_IMAGE,
            ),
    )
}
