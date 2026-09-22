package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.GetWorkspaceNotesService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.application.exception.NoteApprovedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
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

@WebMvcTest(NoteController::class)
class NoteControllerDocsTest : AbstractDocsTest() {
    private companion object {
        const val PARTICIPANT_IMAGE = "https://cdn.example.com/avatars/hong.png"
    }

    @MockkBean
    private lateinit var createNoteService: CreateNoteService

    @MockkBean
    private lateinit var getNotesService: GetNotesService

    @MockkBean
    private lateinit var getWorkspaceNotesService: GetWorkspaceNotesService

    @MockkBean
    private lateinit var getNoteService: GetNoteService

    @MockkBean
    private lateinit var updateNoteService: UpdateNoteService

    @MockkBean
    private lateinit var deleteNoteService: DeleteNoteService

    @Test
    @WithMockMember
    fun `노트를 생성한다`() {
        every { createNoteService(createCommand()) } returns notStartedNoteResult()

        performCreateNote()
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.meetingStatus").value("NOT_STARTED"))
            .andExpect(jsonPath("$.data.meetingStartedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.recordedDurationMs").value(0))
            .andExpect(jsonPath("$.data.activeSessionStartedAt").value(nullValue()))
            .andDo(
                document(
                    identifier = "createNote_Success",
                    resourceDetails = noteResource(
                        "노트 생성",
                        "프로젝트에 새 노트를 생성한다.",
                        "NoteRequest",
                        "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(projectIdParameter()),
                        requestFields(titleRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *notStartedNoteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { createNoteService(createCommand()) }
    }

    /**
     * 화면 단위가 워크스페이스인데 엔드포인트가 프로젝트 단위뿐이라, web 이 프로젝트 수만큼
     * 팬아웃하고 결과를 **서버와 같은 규칙으로 다시 정렬**하고 있었다.
     */
    @Test
    @WithMockMember
    fun `워크스페이스의 노트 목록을 조회한다`() {
        every {
            getWorkspaceNotesService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID)
        } returns listOf(noteProjection())

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.notes[0].projectName").value(DocsFixtures.PROJECT_NAME))
            .andDo(
                document(
                    identifier = "getWorkspaceNotes_Success",
                    resourceDetails = noteResource(
                        "워크스페이스 노트 목록 조회",
                        "워크스페이스의 모든 프로젝트를 가로지르는 노트 목록. 정렬 규칙은 프로젝트 단위 조회와 같다.",
                        responseSchema = "NoteListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notes").description("노트 목록").docsField(JsonFieldType.ARRAY),
                                *noteListResponseFields("data.notes[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `프로젝트의 노트 목록을 조회한다`() {
        every {
            getNotesService(DocsFixtures.MEMBER_ID, DocsFixtures.PROJECT_ID)
        } returns listOf(noteProjection())

        mockMvc.perform(
            get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.notes[0].meetingStatus").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.notes[0].meetingStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.notes[0].lastRecordedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.notes[0].recordedDurationMs").value(6_500))
            .andExpect(jsonPath("$.data.notes[0].activeSessionStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andDo(
                document(
                    identifier = "getNotes_Success",
                    resourceDetails = noteResource(
                        "노트 목록 조회",
                        "프로젝트의 노트 목록을 조회한다. 회의를 기록하기 시작한 시각 내림차순이고, 한 번도 기록하지 않은 노트는 만든 시각으로 선다.",
                        responseSchema = "NoteListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(projectIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notes").description("노트 목록").docsField(JsonFieldType.ARRAY),
                                *noteListResponseFields("data.notes[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트를 조회한다`() {
        every { getNoteService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns noteResult()

        performGetNote()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.meetingStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.recordedDurationMs").value(6_500))
            .andExpect(jsonPath("$.data.activeSessionStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andDo(
                document(
                    identifier = "getNote_Success",
                    resourceDetails = noteResource(
                        "노트 조회",
                        "노트의 기본 정보를 조회한다.",
                        responseSchema = "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *noteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트 제목을 수정한다`() {
        every { updateNoteService(updateCommand()) } returns noteResult()

        performUpdateNote()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.title").value(DocsFixtures.NOTE_TITLE))
            .andDo(
                document(
                    identifier = "updateNote_Success",
                    resourceDetails = noteResource(
                        "노트 수정",
                        "노트 제목을 수정한다.",
                        "NoteRequest",
                        "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(titleRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *noteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트 본문 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        performCreateNote("""{"title":""}""").andDocumentError(
            400,
            "BAD_REQUEST",
            "createNote_BadRequest",
            "노트 생성",
            "프로젝트에 새 노트를 생성한다.",
            "NoteRequest",
            listOf(projectIdParameter()),
            listOf(titleRequestField()),
        )
        performUpdateNote("""{"title":""}""").andDocumentError(
            400,
            "BAD_REQUEST",
            "updateNote_BadRequest",
            "노트 수정",
            "노트 제목을 수정한다.",
            "NoteRequest",
            listOf(noteIdParameter()),
            listOf(titleRequestField()),
        )
    }

    @Test
    @WithMockMember
    fun `프로젝트 노트 API의 찾을 수 없음 예외를 구분해 응답한다`() {
        val cases = listOf(
            Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )
        cases.forEach { (exception, code, suffix) ->
            every { createNoteService(any()) } throws exception
            performCreateNote().andDocumentError(
                404,
                code,
                "createNote_$suffix",
                "노트 생성",
                "프로젝트에 새 노트를 생성한다.",
                "NoteRequest",
                listOf(projectIdParameter()),
                listOf(titleRequestField()),
            )

            every { getNotesService(any(), any()) } throws exception
            mockMvc.perform(
                get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID)
                    .accept(MediaType.APPLICATION_JSON),
            ).andDocumentError(
                404,
                code,
                "getNotes_$suffix",
                "노트 목록 조회",
                "프로젝트의 노트 목록을 조회한다. 회의를 기록하기 시작한 시각 내림차순이고, 한 번도 기록하지 않은 노트는 만든 시각으로 선다.",
                pathParameters = listOf(projectIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `단일 노트 API의 찾을 수 없음 예외를 구분해 응답한다`() {
        val cases = listOf(
            Triple(NoteNotFoundException(), "NOTE_NOT_FOUND", "NoteNotFoundException"),
            Triple(ProjectNotFoundException(), "PROJECT_NOT_FOUND", "ProjectNotFoundException"),
            Triple(WorkspaceNotFoundException(), "WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException"),
        )
        cases.forEach { (exception, code, suffix) ->
            every { getNoteService(any(), any()) } throws exception
            performGetNote().andDocumentError(
                404,
                code,
                "getNote_$suffix",
                "노트 조회",
                "노트의 기본 정보를 조회한다.",
                pathParameters = listOf(noteIdParameter()),
            )

            every { updateNoteService(any()) } throws exception
            performUpdateNote().andDocumentError(
                404,
                code,
                "updateNote_$suffix",
                "노트 수정",
                "노트 제목을 수정한다.",
                "NoteRequest",
                listOf(noteIdParameter()),
                listOf(titleRequestField()),
            )

            every { deleteNoteService(any(), any()) } throws exception
            performDeleteNote().andDocumentError(
                404,
                code,
                "deleteNote_$suffix",
                "노트 삭제",
                "노트를 삭제한다. 전사·요약·채팅이 함께 사라지며 되돌릴 수 없다.",
                pathParameters = listOf(noteIdParameter()),
            )
        }
    }

    @Test
    @WithMockMember
    fun `노트를 삭제한다`() {
        every { deleteNoteService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } just runs

        performDeleteNote()
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteNote_Success",
                    resourceDetails = noteResource(
                        "노트 삭제",
                        "노트를 삭제한다. 전사·요약·채팅이 함께 사라지며 되돌릴 수 없다.",
                    ),
                    snippets = arrayOf(pathParameters(noteIdParameter())),
                ),
            )

        verify(exactly = 1) { deleteNoteService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `기록 중인 회의는 삭제할 수 없다`() {
        every { deleteNoteService(any(), any()) } throws MeetingInProgressException()

        performDeleteNote().andDocumentError(
            409,
            "MEETING_IN_PROGRESS",
            "deleteNote_MeetingInProgressException",
            "노트 삭제",
            "노트를 삭제한다. 전사·요약·채팅이 함께 사라지며 되돌릴 수 없다.",
            pathParameters = listOf(noteIdParameter()),
        )
    }

    @Test
    @WithMockMember
    fun `승인 근거가 된 회의는 삭제할 수 없다`() {
        every { deleteNoteService(any(), any()) } throws NoteApprovedException()

        performDeleteNote().andDocumentError(
            409,
            "NOTE_APPROVED",
            "deleteNote_NoteApprovedException",
            "노트 삭제",
            "노트를 삭제한다. 전사·요약·채팅이 함께 사라지며 되돌릴 수 없다.",
            pathParameters = listOf(noteIdParameter()),
        )
    }

    private fun performCreateNote(content: String = validNoteRequest()): ResultActions = mockMvc.perform(
        post("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun performGetNote(): ResultActions = mockMvc.perform(
        get("/v1/notes/{noteId}", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON),
    )

    private fun performUpdateNote(content: String = validNoteRequest()): ResultActions = mockMvc.perform(
        patch("/v1/notes/{noteId}", DocsFixtures.NOTE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun performDeleteNote(noteId: String = DocsFixtures.NOTE_ID): ResultActions = mockMvc.perform(
        delete("/v1/notes/{noteId}", noteId).accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String? = null,
        pathParameters: List<ParameterDescriptor> = emptyList(),
        requestFields: List<FieldDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = noteResource(summary, description, requestSchema, "AppErrorResponse"),
                snippets = buildList<Snippet> {
                    if (pathParameters.isNotEmpty()) add(pathParameters(*pathParameters.toTypedArray()))
                    if (requestFields.isNotEmpty()) add(requestFields(*requestFields.toTypedArray()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun noteResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Notes")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun titleRequestField(): FieldDescriptor = fieldWithPath("title")
        .description("노트 제목")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.NOTE_TITLE,
            minLength = 1,
            maxLength = 200,
        )

    private fun baseNoteFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        tsidField("$prefix.projectId", "프로젝트의 13자리 TSID", DocsFixtures.PROJECT_ID),
        fieldWithPath("$prefix.title")
            .description("노트 제목")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.NOTE_TITLE, maxLength = 200),
        instantField("$prefix.createdAt", "노트 생성 시각"),
        instantField("$prefix.updatedAt", "노트 수정 시각"),
    )

    /**
     * 노트 상세만 싣는다. 목록은 `NoteListProjection` 이 따로 서고 그쪽에는 이 둘이 없다 —
     * 목록을 워크스페이스 단위로 세우는 일이 별건이라 한꺼번에 넓히지 않았다.
     */
    private fun noteScopeFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("$prefix.projectName")
            .description("프로젝트 이름. 노트 하나만 받은 화면이 프로젝트를 다시 조회하지 않게 싣는다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, minLength = 1, maxLength = 100),
    )

    private fun noteResponseFields(prefix: String): List<FieldDescriptor> = baseNoteFields(prefix) +
        noteScopeFields(prefix) + listOf(
            fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
                type = JsonFieldType.STRING,
                example = "IN_PROGRESS",
                enumValues = MeetingStatus.entries.map { it.name },
            ),
            instantField(
                "$prefix.meetingStartedAt",
                "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)",
                nullable = true,
            ),
            recordedDurationField("$prefix.recordedDurationMs", 6_500),
            instantField(
                "$prefix.activeSessionStartedAt",
                "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
                nullable = true,
            ),
        ) + meetingStartedByFields(prefix) + participantFields(prefix)

    private fun notStartedNoteResponseFields(prefix: String): List<FieldDescriptor> = baseNoteFields(prefix) +
        noteScopeFields(prefix) + listOf(
            fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
                type = JsonFieldType.STRING,
                example = "NOT_STARTED",
                enumValues = MeetingStatus.entries.map { it.name },
            ),
            nullableInstantField("$prefix.meetingStartedAt", "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)"),
            recordedDurationField("$prefix.recordedDurationMs", 0),
            nullableInstantField(
                "$prefix.activeSessionStartedAt",
                "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
            ),
        ) + meetingStartedByFields(prefix, parentIsNull = true) + participantFields(prefix)

    private fun noteListResponseFields(prefix: String): List<FieldDescriptor> = baseNoteFields(prefix) + listOf(
        fieldWithPath("$prefix.projectName")
            .description("그 노트가 속한 프로젝트 이름. 워크스페이스 단위 조회에서 노트마다 다르다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, minLength = 1, maxLength = 100),
        fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
            type = JsonFieldType.STRING,
            example = "IN_PROGRESS",
            enumValues = MeetingStatus.entries.map { it.name },
        ),
        instantField(
            "$prefix.meetingStartedAt",
            "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)",
            nullable = true,
        ),
        instantField("$prefix.lastRecordedAt", "가장 최근 종료된 전사 세션의 시작 시각", nullable = true),
        recordedDurationField("$prefix.recordedDurationMs", 6_500),
        instantField(
            "$prefix.activeSessionStartedAt",
            "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
            nullable = true,
        ),
    ) + meetingStartedByFields(prefix) + participantFields(prefix)

    private fun meetingStartedByFields(prefix: String, parentIsNull: Boolean = false): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.meetingStartedBy")
            .description("회의 시작자 (녹음을 최초로 시작한 유저, 녹음 전이면 null)")
            .docsField(if (parentIsNull) JsonFieldType.NULL else JsonFieldType.OBJECT, nullable = true),
        fieldWithPath("$prefix.meetingStartedBy.userId").optional()
            .description("회의 시작자의 13자리 TSID")
            .docsField(
                JsonFieldType.STRING,
                contractRequired = true,
                example = DocsFixtures.MEMBER_ID,
                pattern = DocsFixtures.TSID_PATTERN,
            ),
        fieldWithPath("$prefix.meetingStartedBy.name").optional()
            .description("회의 시작자 이름")
            .docsField(JsonFieldType.STRING, contractRequired = true, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.meetingStartedBy.email").optional()
            .description("회의 시작자 이메일")
            .docsField(JsonFieldType.STRING, contractRequired = true, example = DocsFixtures.MEMBER_EMAIL),
        fieldWithPath("$prefix.meetingStartedBy.image").optional()
            .description("회의 시작자 프로필 이미지 URL (없으면 null)")
            .docsField(JsonFieldType.STRING, nullable = true, contractRequired = true, example = PARTICIPANT_IMAGE),
    )

    /**
     * 계정 참여자와 계정 없는 임시 참여자가 한 배열에 섞입니다. 예제도 그렇게 두었기 때문에
     * `userId`·`guestId`·`email`·`image`가 원소마다 있고 없고 하는데, REST Docs는 **배열 원소
     * 일부가 null이면 그 경로를 「없다」로 판정**합니다. 그래서 스니펫 검증상 optional이지만
     * 실제 응답은 키를 빼지 않고 `null`을 내보내므로 계약에서는 required입니다.
     */
    private fun participantFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.participants")
            .description("회의 참여자 목록. 워크스페이스 멤버와 계정 없는 임시 참여자가 섞여 이름 오름차순이다. 없으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField(
            "$prefix.participants[].participantId",
            "참여 기록의 13자리 TSID. 화자 지정이 가리키는 값이다",
            DocsFixtures.PARTICIPANT_ID,
        ),
        tsidField(
            "$prefix.participants[].userId",
            "계정 참여자의 13자리 TSID (임시 참여자면 null)",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        tsidField(
            "$prefix.participants[].guestId",
            "임시 참여자의 13자리 TSID (계정 참여자면 null)",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.participants[].name")
            .description("참여자 이름. 계정 이름이거나 임시 참여자 이름이며 항상 있다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.participants[].email").optional()
            .description("참여자 이메일 (임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_EMAIL,
            ),
        fieldWithPath("$prefix.participants[].image").optional()
            .description("참여자 프로필 이미지 URL (없거나 임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = PARTICIPANT_IMAGE,
            ),
    )

    private fun nullableInstantField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
        .description(description)
        .docsField(
            JsonFieldType.NULL,
            nullable = true,
            format = "date-time",
            example = DocsFixtures.OCCURRED_AT.toString(),
        )

    private fun recordedDurationField(path: String, example: Long): FieldDescriptor = fieldWithPath(path)
        .description(
            "ACTIVE였고 종료된 COMPLETED/INTERRUPTED 세션의 startedAt~endedAt 구간만 합산한 누적 녹음 시간(ms), READY 중단과 진행 중 구간은 0",
        )
        .docsField(JsonFieldType.NUMBER, example = example, format = "int64", minimum = 0)

    private fun projectIdParameter() = tsidParameter(
        "projectId",
        "프로젝트의 13자리 TSID",
        DocsFixtures.PROJECT_ID,
    )

    private fun noteIdParameter() = tsidParameter(
        "noteId",
        "노트의 13자리 TSID",
        DocsFixtures.NOTE_ID,
    )

    private fun validNoteRequest(): String = objectMapper.writeValueAsString(mapOf("title" to DocsFixtures.NOTE_TITLE))

    private fun createCommand() = CreateNoteCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.NOTE_TITLE,
    )

    private fun updateCommand() = UpdateNoteCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        DocsFixtures.NOTE_TITLE,
    )

    private fun noteResult() = NoteResult(
        DocsFixtures.NOTE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.NOTE_TITLE,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        MeetingStatus.IN_PROGRESS,
        DocsFixtures.OCCURRED_AT,
        6_500,
        DocsFixtures.OCCURRED_AT,
        meetingStartedBy(),
        participants(),
    )

    private fun notStartedNoteResult() = NoteResult(
        DocsFixtures.NOTE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.WORKSPACE_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.NOTE_TITLE,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        MeetingStatus.NOT_STARTED,
        null,
        0,
        null,
        null,
        participants(),
    )

    private fun noteProjection() = NoteListProjection(
        DocsFixtures.NOTE_ID,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.NOTE_TITLE,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        MeetingStatus.IN_PROGRESS,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        6_500,
        DocsFixtures.OCCURRED_AT,
        meetingStartedBy(),
        participants(),
    )

    /**
     * 시작자와 참여자는 **다른 타입**입니다. 시작자는 언제나 계정이고 참여자만 계정이 없을 수
     * 있어서, 하나로 두면 시작자 쪽 계약에 `null`일 수 있다는 거짓말이 실립니다.
     */
    private fun meetingStartedBy() = NoteUserInfo(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.MEMBER_NAME,
        DocsFixtures.MEMBER_EMAIL,
        PARTICIPANT_IMAGE,
    )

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
}
