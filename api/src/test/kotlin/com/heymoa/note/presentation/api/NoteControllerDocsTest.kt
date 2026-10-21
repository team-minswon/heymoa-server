package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.GetWorkspaceNotesService
import com.heymoa.note.application.UpdateNoteContextService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteAutoEndInfo
import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.application.dto.UpdateNoteContextCommand
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.NoteDocumentation
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var createNoteService: CreateNoteService

    @Autowired
    private lateinit var getNotesService: GetNotesService

    @Autowired
    private lateinit var getWorkspaceNotesService: GetWorkspaceNotesService

    @Autowired
    private lateinit var getNoteService: GetNoteService

    @Autowired
    private lateinit var updateNoteService: UpdateNoteService

    @Autowired
    private lateinit var updateNoteContextService: UpdateNoteContextService

    @Autowired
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
                                *NoteDocumentation.notStartedNoteResponseFields("data").toTypedArray(),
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
            getWorkspaceNotesService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                20,
                DocsFixtures.OCCURRED_AT,
                DocsFixtures.NOTE_ID,
                MeetingStatus.PAUSED,
            )
        } returns NoteListPage(
            listOf(
                noteProjection().copy(
                    meetingStatus = MeetingStatus.PAUSED,
                    activeSessionStartedAt = null,
                    pausedAt = DocsFixtures.OCCURRED_AT,
                ),
            ),
            hasMore = true,
            nextCursor = NoteListCursor(DocsFixtures.OCCURRED_AT, DocsFixtures.NOTE_ID),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID)
                .param("limit", "20")
                .param("afterSortedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterNoteId", DocsFixtures.NOTE_ID)
                .param("meetingStatus", "PAUSED")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.notes[0].meetingStatus").value("PAUSED"))
            .andExpect(jsonPath("$.data.notes[0].pausedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.hasMore").value(true))
            .andExpect(jsonPath("$.data.nextSortedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.nextNoteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.notes[0].projectName").value(DocsFixtures.PROJECT_NAME))
            .andDo(
                document(
                    identifier = "getWorkspaceNotes_Success",
                    resourceDetails = noteResource(
                        "워크스페이스 노트 목록 조회",
                        "워크스페이스의 모든 프로젝트를 가로지르는 노트 목록. 정렬 규칙은 프로젝트 단위 조회와 같다. $PAGING_DESCRIPTION",
                        responseSchema = "NoteListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)),
                        queryParameters(*pagingParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *pagingResponseFields().toTypedArray(),
                                fieldWithPath("data.notes").description("노트 목록").docsField(JsonFieldType.ARRAY),
                                *NoteDocumentation.noteListResponseFields("data.notes[]", paused = true).toTypedArray(),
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
        } returns NoteListPage(listOf(noteProjection()), hasMore = false, nextCursor = null)

        mockMvc.perform(
            get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.hasMore").value(false))
            .andExpect(jsonPath("$.data.nextSortedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.nextNoteId").value(nullValue()))
            .andExpect(jsonPath("$.data.notes[0].meetingStatus").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.notes[0].meetingStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.notes[0].lastRecordedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.notes[0].recordedDurationMs").value(6_500))
            .andExpect(jsonPath("$.data.notes[0].activeSessionStartedAt").value(DocsFixtures.OCCURRED_AT.toString()))
            .andExpect(jsonPath("$.data.notes[0].pausedAt").value(nullValue()))
            .andDo(
                document(
                    identifier = "getNotes_Success",
                    resourceDetails = noteResource(
                        "노트 목록 조회",
                        "프로젝트의 노트 목록을 조회한다. 회의를 기록하기 시작한 시각 내림차순이고, 한 번도 기록하지 않은 노트는 만든 시각으로 선다. $PAGING_DESCRIPTION",
                        responseSchema = "NoteListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(projectIdParameter()),
                        queryParameters(*pagingParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *pagingResponseFields().toTypedArray(),
                                fieldWithPath("data.notes").description("노트 목록").docsField(JsonFieldType.ARRAY),
                                *NoteDocumentation.noteListResponseFields("data.notes[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트 목록의 쪽 크기가 범위를 벗어나면 잘못된 요청을 응답한다`() {
        listOf("0", "101").forEach { limit ->
            mockMvc.perform(
                get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID)
                    .param("limit", limit)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
            mockMvc.perform(
                get("/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID)
                    .param("limit", limit)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getNotesService(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { getWorkspaceNotesService(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `노트 목록의 회의 상태 필터가 없는 값이면 잘못된 요청을 응답한다`() {
        listOf(
            "/v1/projects/${DocsFixtures.PROJECT_ID}/notes",
            "/v1/workspaces/${DocsFixtures.WORKSPACE_ID}/notes",
        ).forEach {
            mockMvc.perform(get(it).param("meetingStatus", "STOPPED").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getNotesService(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { getWorkspaceNotesService(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `노트 목록의 커서 시각이 지원 범위 밖이면 잘못된 요청을 응답한다`() {
        listOf(
            "+1000000000-01-01T00:00:00Z",
            "1969-12-31T23:59:59.999999Z",
            "+10000-01-01T00:00:00Z",
        ).forEach { afterSortedAt ->
            mockMvc.perform(
                get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID)
                    .param("afterSortedAt", afterSortedAt)
                    .param("afterNoteId", DocsFixtures.NOTE_ID)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
            mockMvc.perform(
                get("/v1/workspaces/{workspaceId}/notes", DocsFixtures.WORKSPACE_ID)
                    .param("afterSortedAt", afterSortedAt)
                    .param("afterNoteId", DocsFixtures.NOTE_ID)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getNotesService(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { getWorkspaceNotesService(any(), any(), any(), any(), any(), any()) }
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
                                *NoteDocumentation.noteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `자동으로 종료된 노트를 조회하면 종료 주체와 사유를 함께 응답한다`() {
        val ended = noteResult().copy(
            meetingStatus = MeetingStatus.ENDED,
            meetingEndedAt = DocsFixtures.OCCURRED_AT,
            activeSessionStartedAt = null,
            autoEnd = NoteAutoEndInfo(
                endedBy = MeetingEndedBy.SYSTEM,
                reason = MeetingEndReason.PAUSE_TIMEOUT,
                pausedAt = DocsFixtures.OCCURRED_AT,
                pausedBusinessDays = 3,
            ),
        )
        every { getNoteService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns ended

        performGetNote()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.autoEnd.endedBy").value("SYSTEM"))
            .andExpect(jsonPath("$.data.autoEnd.reason").value("PAUSE_TIMEOUT"))
            .andExpect(jsonPath("$.data.autoEnd.scheduledAt").value(nullValue()))
            .andDo(
                document(
                    identifier = "getNote_AutoEnded",
                    resourceDetails = noteResource(
                        "노트 조회",
                        "노트의 기본 정보를 조회한다.",
                        responseSchema = "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *NoteDocumentation.noteResponseFields(
                                    "data",
                                    endedAtIsNull = false,
                                    activeSessionIsNull = true,
                                    autoEndIsNull = false,
                                ).toTypedArray(),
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
                                *NoteDocumentation.noteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `회의 맥락을 바꾼다`() {
        every { updateNoteContextService(contextCommand()) } returns noteResult()

        performUpdateContext()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.contextTopic").value("분기 로드맵 점검"))
            .andExpect(jsonPath("$.data.contextBackground").value("3분기 출시 일정과 담당자를 정한다."))
            .andDo(
                document(
                    identifier = "updateNoteContext_Success",
                    resourceDetails = noteResource(
                        CONTEXT_SUMMARY,
                        CONTEXT_DESCRIPTION,
                        "NoteContextRequest",
                        "NoteResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(*contextRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *NoteDocumentation.noteResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { updateNoteContextService(contextCommand()) }
    }

    @Test
    @WithMockMember
    fun `회의 맥락 요청의 길이가 넘으면 잘못된 요청을 응답한다`() {
        performUpdateContext(
            """{"topic":"${"가".repeat(201)}"}""",
        ).andDocumentContextError(400, "BAD_REQUEST", "BadRequest")
        performUpdateContext("""{"background":"${"가".repeat(1001)}"}""").andExpect(status().isBadRequest)

        verify(exactly = 0) { updateNoteContextService(any()) }
    }

    @Test
    @WithMockMember
    fun `회의 맥락 수정의 찾을 수 없음과 종료 예외를 구분해 응답한다`() {
        listOf(
            Triple(NoteNotFoundException(), 404, "NOTE_NOT_FOUND"),
            Triple(WorkspaceNotFoundException(), 404, "WORKSPACE_NOT_FOUND"),
            Triple(MeetingAlreadyEndedException(), 409, "MEETING_ALREADY_ENDED"),
        ).forEach { (exception, status, code) ->
            every { updateNoteContextService(any()) } throws exception
            performUpdateContext().andDocumentContextError(status, code, exception.javaClass.simpleName)
        }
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

            every { getNotesService(any(), any(), any(), any(), any(), any()) } throws exception
            mockMvc.perform(
                get("/v1/projects/{projectId}/notes", DocsFixtures.PROJECT_ID)
                    .accept(MediaType.APPLICATION_JSON),
            ).andDocumentError(
                404,
                code,
                "getNotes_$suffix",
                "노트 목록 조회",
                "프로젝트의 노트 목록을 조회한다. 회의를 기록하기 시작한 시각 내림차순이고, 한 번도 기록하지 않은 노트는 만든 시각으로 선다. $PAGING_DESCRIPTION",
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
                "회의 상태·분석·승인과 무관하게 노트를 삭제한다. 전사·요약·검토본과 회의 지식이 함께 사라지며 되돌릴 수 없다. 프로젝트 할 일과 개인 대화는 유지한다.",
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
                        "회의 상태·분석·승인과 무관하게 노트를 삭제한다. 전사·요약·검토본과 회의 지식이 함께 사라지며 되돌릴 수 없다. 프로젝트 할 일과 개인 대화는 유지한다.",
                    ),
                    snippets = arrayOf(pathParameters(noteIdParameter())),
                ),
            )

        verify(exactly = 1) { deleteNoteService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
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

    private fun performUpdateContext(
        content: String = """{"topic":"분기 로드맵 점검","background":"3분기 출시 일정과 담당자를 정한다."}""",
    ) = mockMvc.perform(
        put("/v1/notes/{noteId}/context", DocsFixtures.NOTE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun ResultActions.andDocumentContextError(status: Int, code: String, suffix: String) = andDocumentError(
        status,
        code,
        "updateNoteContext_$suffix",
        CONTEXT_SUMMARY,
        CONTEXT_DESCRIPTION,
        "NoteContextRequest",
        listOf(noteIdParameter()),
        contextRequestFields(),
    )

    private fun contextCommand() = UpdateNoteContextCommand(
        DocsFixtures.MEMBER_ID,
        DocsFixtures.NOTE_ID,
        "분기 로드맵 점검",
        "3분기 출시 일정과 담당자를 정한다.",
    )

    private fun contextRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("topic")
            .description("회의 주제(한 줄, 200자). 생략하거나 비우면 지워진다")
            .docsField(JsonFieldType.STRING, optional = true, nullable = true, example = "분기 로드맵 점검", maxLength = 200),
        fieldWithPath("background")
            .description("회의 배경(여러 줄, 1,000자). 생략하거나 비우면 지워진다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = "3분기 출시 일정과 담당자를 정한다.",
                maxLength = 1000,
            ),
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

    private fun pagingParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("limit")
            .description("한 쪽 크기. 보내지 않으면 쪽으로 끊지 않고 커서 뒤(커서도 없으면 처음부터)의 전건을 돌려준다")
            .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
        parameterWithName("afterSortedAt")
            .description(
                "이어 읽기 커서의 정렬 시각(1970-01-01T00:00:00Z ~ 9999-12-31T23:59:59.999999Z, 밖이면 짝 여부와 무관하게 400). 응답의 nextSortedAt 을 그대로 보낸다. afterNoteId 와 함께 보낸다",
            )
            .docsParameter(optional = true, example = DocsFixtures.OCCURRED_AT.toString(), format = "date-time"),
        parameterWithName("afterNoteId")
            .description("커서의 짝. 같은 시각 안에서 이 id 보다 작은 것부터. 응답의 nextNoteId 를 그대로 보낸다")
            .docsParameter(optional = true, example = DocsFixtures.NOTE_ID, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("meetingStatus")
            .description(
                "이 회의 상태의 노트만(예: PAUSED 로 중지된 회의만). 쪽을 자르기 전에 거르므로 커서로 끝까지 읽으면 빠짐이 없다. 보내지 않으면 모든 상태, 없는 값이면 400",
            )
            .docsParameter(optional = true, example = "PAUSED", enumValues = MeetingStatus.entries.map { it.name }),
    )

    private fun pagingResponseFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.hasMore")
            .description("뒤에 더 있는지. limit 을 보내지 않았으면 항상 false")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        // 마지막 쪽에서는 null 이라 restdocs 검증상 optional 이지만 키는 항상 있으므로 계약은 required 다.
        fieldWithPath("data.nextSortedAt")
            .description("다음 요청의 afterSortedAt. hasMore 가 false 면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = DocsFixtures.OCCURRED_AT.toString(),
                format = "date-time",
                contractRequired = true,
            ),
        tsidField(
            "data.nextNoteId",
            "다음 요청의 afterNoteId. hasMore 가 false 면 null",
            DocsFixtures.NOTE_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
    )

    private fun titleRequestField(): FieldDescriptor = fieldWithPath("title")
        .description("노트 제목")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.NOTE_TITLE,
            minLength = 1,
            maxLength = 200,
        )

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
        null,
        6_500,
        DocsFixtures.OCCURRED_AT,
        meetingStartedBy(),
        participants(),
        contextTopic = "분기 로드맵 점검",
        contextBackground = "3분기 출시 일정과 담당자를 정한다.",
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
        null,
        0,
        null,
        null,
        participants(),
        contextTopic = "분기 로드맵 점검",
        contextBackground = "3분기 출시 일정과 담당자를 정한다.",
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
        null,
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
        NoteDocumentation.PARTICIPANT_IMAGE,
    )

    /** 계정 참여자와 임시 참여자를 함께 둡니다 — 한 배열에 섞이는 것이 이 계약의 요점입니다. */
    private fun participants() = listOf(
        NoteParticipantInfo(
            participantId = DocsFixtures.PARTICIPANT_ID,
            userId = DocsFixtures.MEMBER_ID,
            guestId = null,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
            image = NoteDocumentation.PARTICIPANT_IMAGE,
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

private const val CONTEXT_SUMMARY = "회의 맥락 수정"
private const val CONTEXT_DESCRIPTION =
    "회의의 주제와 배경을 통째로 바꾼다(앞뒤 공백은 지우고 빈 값은 비운다). 종료된 회의는 409 MEETING_ALREADY_ENDED. 열린 전사 연결에는 반영되지 않고 다음 연결(재연결·재개)부터 전사 인식에 쓰인다."

private const val PAGING_DESCRIPTION =
    "limit 과 (afterSortedAt, afterNoteId) 커서로 쪽을 끊을 수 있다. 커서는 둘을 함께 보내며, 유효한 커서 값 중 하나만 오면 처음부터 읽는다(범위 밖 시각은 먼저 400). limit 이 없으면 커서 뒤의 전건을 돌려준다."
