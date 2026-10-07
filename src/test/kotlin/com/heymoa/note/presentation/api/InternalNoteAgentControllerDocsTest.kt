package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.common.application.FieldPatch
import com.heymoa.common.application.Patched
import com.heymoa.note.application.CreateNoteAgendaService
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteAgendaService
import com.heymoa.note.application.GetNoteAgendasService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.PatchNoteAgendaHandler
import com.heymoa.note.application.PatchNoteHandler
import com.heymoa.note.application.ReplaceNoteGuestParticipantsService
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.CreatedNoteGuestParticipant
import com.heymoa.note.application.dto.NoteAgendaResult
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.application.dto.PatchNoteAgendaCommand
import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.NoteDocumentation
import com.heymoa.support.docs.agentReadQueryParameters
import com.heymoa.support.docs.agentReadResource
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.domain.WorkspaceGuest
import io.mockk.every
import io.mockk.verify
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
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class InternalNoteAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getNoteService: GetNoteService

    @Autowired private lateinit var getAgendas: GetNoteAgendasService

    @Autowired private lateinit var createNoteService: CreateNoteService

    @Autowired private lateinit var patchNote: PatchNoteHandler

    @Autowired private lateinit var createAgenda: CreateNoteAgendaService

    @Autowired private lateinit var patchAgenda: PatchNoteAgendaHandler

    @Autowired private lateinit var deleteAgenda: DeleteNoteAgendaService

    @Autowired private lateinit var replaceParticipants: ReplaceNoteParticipantsService

    @Autowired private lateinit var createGuestParticipant: CreateNoteGuestParticipantService

    @Autowired private lateinit var replaceGuestParticipants: ReplaceNoteGuestParticipantsService

    private val note = DocsFixtures.NOTE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val agendaId = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val noteDescription = "노트의 기본 정보와 참석자를 조회한다."
    private val project = DocsFixtures.PROJECT_ID
    private val createNoteDescription = "프로젝트에 노트를 만든다. 만든 사람이 첫 참여자다. 공개 경로와 같은 요청이다."
    private val updateNoteDescription =
        "노트 제목을 바꾼다. 판 대신 승인 카드에 보인 바뀌기 전 제목(`before`)을 받고, 노트를 잠근 뒤 지금 제목이 그와 " +
            "다르면 에이전트 제목으로 덮고 `overwritten` 에 `title` 을 싣는다."
    private val createAgendaDescription = "노트에 사전 안건을 더한다. 회의가 끝났으면 거절한다. 공개 경로와 같은 요청이다."
    private val updateAgendaDescription =
        "사전 안건 내용을 바꾼다. 판 대신 승인 카드에 보인 바뀌기 전 내용(`before`)을 받고, 지금 내용이 그와 다르면 " +
            "에이전트 내용으로 덮고 `overwritten` 에 `content` 를 싣는다. 회의가 끝났으면 거절한다."
    private val deleteAgendaDescription = "사전 안건을 지운다. 지운 뒤라 `data` 없이 `target` 만 싣는다. 회의가 끝났으면 거절한다."
    private val replaceParticipantsDescription =
        "노트의 계정 참여자를 보낸 목록으로 통째로 바꾼다. 공개 경로와 같은 요청이고, 에이전트는 `expectedUserIds` 를 " +
            "보내지 않아 비교 없이 덮는다. 응답 참여자에 이메일이 없다."
    private val createGuestDescription =
        "이름으로 임시 참여자를 만들어 노트에 넣는다. 공개 경로와 같은 요청이다. 응답 참여자에 이메일이 없다."
    private val replaceGuestsDescription =
        "노트의 임시 참여자를 보낸 목록으로 통째로 바꾼다. 공개 경로와 같은 요청이고, 에이전트는 `expectedGuestIds` 를 " +
            "보내지 않아 비교 없이 덮는다."

    @Test
    fun `에이전트가 노트 상세를 읽는다`() {
        every { getNoteService(user, note) } returns noteResult()

        performRead("/internal/v1/notes/{noteId}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.noteId").value(note))
            .andExpect(jsonPath("$.data.participants[0].participantId").value(DocsFixtures.PARTICIPANT_ID))
            .andExpect(jsonPath("$.data.participants[0].email").doesNotExist())
            .andExpect(jsonPath("$.data.meetingStartedBy.email").doesNotExist())
            .andDo(
                document(
                    identifier = "getAgentNote_Success",
                    resourceDetails = agentReadResource("에이전트용 노트 조회", noteDescription, "InternalNoteResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *NoteDocumentation.noteResponseFields("data")
                                    .filterNot { it.path.endsWith(".email") }.toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 노트를 읽으면 찾을 수 없다`() {
        every { getNoteService(user, note) } throws NoteNotFoundException()

        performRead("/internal/v1/notes/{noteId}")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentNote_NoteNotFoundException",
                    resourceDetails = agentReadResource("에이전트용 노트 조회", noteDescription, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 사전 안건 목록을 읽는다`() {
        every { getAgendas(user, note) } returns listOf(
            NoteAgendaResult(agendaId, "배포 일정 확인", user, Instant.parse(DocsFixtures.OCCURRED_AT.toString())),
        )

        performRead("/internal/v1/notes/{noteId}/agendas")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendas[0].agendaId").value(agendaId))
            .andDo(
                document(
                    identifier = "getAgentNoteAgendas_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 사전 안건 목록 조회",
                        "노트의 사전 안건을 만든 순서로 조회한다.",
                        "NoteAgendaListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.agendas")
                                    .description("만든 순서의 사전 안건")
                                    .docsField(JsonFieldType.ARRAY),
                                *agendaFields("data.agendas[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 노트를 만든다`() {
        every { createNoteService(CreateNoteCommand(user, project, DocsFixtures.NOTE_TITLE)) } returns noteResult()

        performWrite(
            post("/internal/v1/projects/{projectId}/notes", project),
            """{"title":"${DocsFixtures.NOTE_TITLE}"}""",
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.data.noteId").value(note))
            .andExpect(jsonPath("$.data.data.participants[0].email").doesNotExist())
            .andExpect(jsonPath("$.data.target.kind").value("NOTE"))
            .andDo(
                document(
                    identifier = "createAgentNote_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 노트 생성",
                        createNoteDescription,
                        "AgentWriteNoteResponse",
                        "NoteRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(projectParameter()),
                        agentWriteQueryParameters(),
                        requestFields(titleField("title")),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *internalNoteFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.NOTE, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 바꾼 노트 제목은 바꾼 필드만 덮고 덮은 필드를 알린다`() {
        val command = PatchNoteCommand(user, note, FieldPatch(DocsFixtures.NOTE_TITLE, "지난 주간 회의"))
        every { patchNote(command) } returns Patched(noteResult(), listOf("title"))

        performWrite(patch("/internal/v1/notes/{noteId}", note), titleChange())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.overwritten[0]").value("title"))
            .andDo(
                document(
                    identifier = "updateAgentNote_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 노트 수정",
                        updateNoteDescription,
                        "AgentPatchNoteResponse",
                        "PatchNoteRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("title").description("바꿀 제목과 승인 카드에 보인 바뀌기 전 제목")
                                .docsField(JsonFieldType.OBJECT),
                            titleField("title.value"),
                            fieldWithPath("title.before").description("승인 카드에 보인 바뀌기 전 제목")
                                .docsField(JsonFieldType.STRING, example = "지난 주간 회의"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *internalNoteFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.NOTE, note, patch = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 노트의 제목을 바꾸면 찾을 수 없다`() {
        every { patchNote(any()) } throws NoteNotFoundException()

        performWrite(patch("/internal/v1/notes/{noteId}", note), titleChange())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "updateAgentNote_NoteNotFoundException",
                    agentWriteResource("에이전트용 노트 수정", updateNoteDescription, "AppErrorResponse", "PatchNoteRequest"),
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 빈 제목을 보내면 서비스를 부르지 않고 잘못된 요청이다`() {
        performWrite(patch("/internal/v1/notes/{noteId}", note), """{"title":{"value":" ","before":"회의"}}""")
            .andExpect(status().isBadRequest)

        verify(exactly = 0) { patchNote(any()) }
    }

    @Test
    fun `에이전트가 승인받은 사전 안건을 더한다`() {
        every { createAgenda(user, note, "배포 일정 확인") } returns agendaResult("배포 일정 확인")

        performWrite(post("/internal/v1/notes/{noteId}/agendas", note), """{"content":"배포 일정 확인"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.target.id").value(agendaId))
            .andDo(
                document(
                    identifier = "createAgentNoteAgenda_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 사전 안건 생성",
                        createAgendaDescription,
                        "AgentWriteNoteAgendaResponse",
                        "NoteAgendaRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(agendaContentField("content")),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agendaFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.AGENDA, agendaId).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `회의가 끝난 노트에는 에이전트가 사전 안건을 더하지 못한다`() {
        every { createAgenda(user, note, "배포 일정 확인") } throws NoteAgendaFrozenException()

        performWrite(post("/internal/v1/notes/{noteId}/agendas", note), """{"content":"배포 일정 확인"}""")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("MEETING_ALREADY_ENDED"))
            .andDo(
                errorDocument(
                    "createAgentNoteAgenda_NoteAgendaFrozenException",
                    agentWriteResource(
                        "에이전트용 사전 안건 생성",
                        createAgendaDescription,
                        "AppErrorResponse",
                        "NoteAgendaRequest",
                    ),
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 바꾼 사전 안건은 바꾼 필드만 덮는다`() {
        val command = PatchNoteAgendaCommand(user, note, agendaId, FieldPatch("배포 일정 다시 확인", "배포 일정 확인"))
        every { patchAgenda(command) } returns Patched(agendaResult("배포 일정 다시 확인"), emptyList())

        performWrite(put(AGENDA_PATH, note, agendaId), agendaChange())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.overwritten").isEmpty)
            .andDo(
                document(
                    identifier = "updateAgentNoteAgenda_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 사전 안건 수정",
                        updateAgendaDescription,
                        "AgentPatchNoteAgendaResponse",
                        "PatchNoteAgendaRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), agendaParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("content").description("바꿀 내용과 승인 카드에 보인 바뀌기 전 내용")
                                .docsField(JsonFieldType.OBJECT),
                            agendaContentField("content.value"),
                            fieldWithPath("content.before").description("승인 카드에 보인 바뀌기 전 내용")
                                .docsField(JsonFieldType.STRING, example = "배포 일정 확인"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agendaFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.AGENDA, agendaId, patch = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 사전 안건을 바꾸면 찾을 수 없다`() {
        every { patchAgenda(any()) } throws NoteAgendaNotFoundException()

        performWrite(put(AGENDA_PATH, note, agendaId), agendaChange())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(
                errorDocument(
                    "updateAgentNoteAgenda_NoteAgendaNotFoundException",
                    agentWriteResource(
                        "에이전트용 사전 안건 수정",
                        updateAgendaDescription,
                        "AppErrorResponse",
                        "PatchNoteAgendaRequest",
                    ),
                    noteParameter(),
                    agendaParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 사전 안건을 지운다`() {
        every { deleteAgenda(user, note, agendaId) } returns Unit

        performWrite(delete(AGENDA_PATH, note, agendaId), null)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.data").doesNotExist())
            .andExpect(jsonPath("$.data.target.kind").value("AGENDA"))
            .andDo(
                document(
                    identifier = "deleteAgentNoteAgenda_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 사전 안건 삭제",
                        deleteAgendaDescription,
                        "AgentWriteTargetResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), agendaParameter()),
                        agentWriteQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agentWriteFields(AgentWriteTargetKind.AGENDA, agendaId).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 사전 안건을 지우면 찾을 수 없다`() {
        every { deleteAgenda(user, note, agendaId) } throws NoteAgendaNotFoundException()

        performWrite(delete(AGENDA_PATH, note, agendaId), null)
            .andExpect(status().isNotFound)
            .andDo(
                errorDocument(
                    "deleteAgentNoteAgenda_NoteAgendaNotFoundException",
                    agentWriteResource("에이전트용 사전 안건 삭제", deleteAgendaDescription, "AppErrorResponse"),
                    noteParameter(),
                    agendaParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 계정 참여자 목록으로 바꾼다`() {
        every { replaceParticipants(ReplaceNoteParticipantsCommand(user, note, listOf(user))) } returns participants()

        performWrite(put("/internal/v1/notes/{noteId}/participants", note), """{"userIds":["$user"]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.data.participants[0].email").doesNotExist())
            .andExpect(jsonPath("$.data.target.kind").value("NOTE_PARTICIPANTS"))
            .andDo(
                document(
                    identifier = "replaceAgentNoteParticipants_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 노트 참여자 교체",
                        replaceParticipantsDescription,
                        "AgentWriteNoteParticipantListResponse",
                        "NoteParticipantsRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("userIds")
                                .description("참여자로 남길 유저의 13자리 TSID 목록(최대 200개). 여기 없는 참여자는 지워진다")
                                .docsField(JsonFieldType.ARRAY),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *internalParticipantFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.NOTE_PARTICIPANTS, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 노트의 참여자를 바꾸면 찾을 수 없다`() {
        every { replaceParticipants(any()) } throws NoteNotFoundException()

        performWrite(put("/internal/v1/notes/{noteId}/participants", note), """{"userIds":["$user"]}""")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                errorDocument(
                    "replaceAgentNoteParticipants_NoteNotFoundException",
                    agentWriteResource(
                        "에이전트용 노트 참여자 교체",
                        replaceParticipantsDescription,
                        "AppErrorResponse",
                        "NoteParticipantsRequest",
                    ),
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 임시 참여자를 만들어 넣는다`() {
        every {
            createGuestParticipant(CreateNoteGuestParticipantCommand(user, note, DocsFixtures.GUEST_NAME))
        } returns CreatedNoteGuestParticipant(DocsFixtures.GUEST_PARTICIPANT_ID, participants())

        performWrite(
            post("/internal/v1/notes/{noteId}/participants/guests", note),
            """{"displayName":"${DocsFixtures.GUEST_NAME}"}""",
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.data.participantId").value(DocsFixtures.GUEST_PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "createAgentNoteGuestParticipant_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 임시 참여자 생성",
                        createGuestDescription,
                        "AgentWriteCreatedNoteGuestParticipantResponse",
                        "NoteGuestParticipantRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("displayName").description("임시 참여자 이름. 앞뒤 공백과 제어문자는 저장 전에 정리된다")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = DocsFixtures.GUEST_NAME,
                                    maxLength = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField(
                                    "data.data.participantId",
                                    "방금 만든 참여 기록의 13자리 TSID. 화자 지정이 가리키는 값이다",
                                    DocsFixtures.GUEST_PARTICIPANT_ID,
                                ),
                                *internalParticipantFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.NOTE_PARTICIPANTS, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 노트에 임시 참여자를 넣으면 찾을 수 없다`() {
        every { createGuestParticipant(any()) } throws NoteNotFoundException()

        performWrite(
            post("/internal/v1/notes/{noteId}/participants/guests", note),
            """{"displayName":"${DocsFixtures.GUEST_NAME}"}""",
        )
            .andExpect(status().isNotFound)
            .andDo(
                errorDocument(
                    "createAgentNoteGuestParticipant_NoteNotFoundException",
                    agentWriteResource(
                        "에이전트용 임시 참여자 생성",
                        createGuestDescription,
                        "AppErrorResponse",
                        "NoteGuestParticipantRequest",
                    ),
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `에이전트가 승인받은 임시 참여자 목록으로 바꾼다`() {
        val command = ReplaceNoteGuestParticipantsCommand(user, note, listOf(DocsFixtures.GUEST_ID))
        every { replaceGuestParticipants(command) } returns participants()

        performWrite(
            put("/internal/v1/notes/{noteId}/participants/guests", note),
            """{"guestIds":["${DocsFixtures.GUEST_ID}"]}""",
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    identifier = "replaceAgentNoteGuestParticipants_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 임시 참여자 교체",
                        replaceGuestsDescription,
                        "AgentWriteNoteParticipantListResponse",
                        "NoteGuestParticipantsRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("guestIds")
                                .description("이 회의의 임시 참여자로 둘 임시 참여자 13자리 TSID 목록. 빈 배열이면 전원 뺀다")
                                .docsField(JsonFieldType.ARRAY, example = listOf(DocsFixtures.GUEST_ID)),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *internalParticipantFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.NOTE_PARTICIPANTS, note).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 노트의 임시 참여자를 바꾸면 찾을 수 없다`() {
        every { replaceGuestParticipants(any()) } throws NoteNotFoundException()

        performWrite(
            put("/internal/v1/notes/{noteId}/participants/guests", note),
            """{"guestIds":["${DocsFixtures.GUEST_ID}"]}""",
        )
            .andExpect(status().isNotFound)
            .andDo(
                errorDocument(
                    "replaceAgentNoteGuestParticipants_NoteNotFoundException",
                    agentWriteResource(
                        "에이전트용 임시 참여자 교체",
                        replaceGuestsDescription,
                        "AppErrorResponse",
                        "NoteGuestParticipantsRequest",
                    ),
                    noteParameter(),
                ),
            )
    }

    @Test
    fun `읽기 쿼리 파라미터가 빠지면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}", note)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("requestedBy", user),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { getNoteService(any(), any()) }
    }

    private fun performWrite(builder: MockHttpServletRequestBuilder, body: String?): ResultActions {
        builder.header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .accept(MediaType.APPLICATION_JSON)
        body?.let { builder.contentType(MediaType.APPLICATION_JSON).content(it) }
        return mockMvc.perform(builder)
    }

    private fun errorDocument(identifier: String, details: ResourceSnippetDetails, vararg path: ParameterDescriptor) =
        document(
            identifier = identifier,
            resourceDetails = details,
            snippets = arrayOf(
                pathParameters(*path),
                agentWriteQueryParameters(),
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
            ),
        )

    private fun titleChange() = """{"title":{"value":"${DocsFixtures.NOTE_TITLE}","before":"지난 주간 회의"}}"""

    private fun agendaChange() = """{"content":{"value":"배포 일정 다시 확인","before":"배포 일정 확인"}}"""

    private fun projectParameter() = tsidParameter("projectId", "프로젝트의 13자리 TSID", project)

    private fun agendaParameter() = tsidParameter("agendaId", "사전 안건의 13자리 TSID", agendaId)

    private fun agendaResult(content: String) =
        NoteAgendaResult(agendaId, content, user, Instant.parse(DocsFixtures.OCCURRED_AT.toString()))

    private fun titleField(path: String) = fieldWithPath(path).description("노트 제목")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.NOTE_TITLE,
            minLength = 1,
            maxLength = Note.MAX_TITLE_LENGTH,
        )

    private fun agendaContentField(path: String) = fieldWithPath(path).description("안건 내용")
        .docsField(
            JsonFieldType.STRING,
            example = "배포 일정 다시 확인",
            minLength = 1,
            maxLength = NoteAgenda.MAX_CONTENT_LENGTH,
        )

    private fun internalNoteFields(prefix: String): List<FieldDescriptor> =
        NoteDocumentation.noteResponseFields(prefix).filterNot { it.path.endsWith(".email") }

    private fun internalParticipantFields(prefix: String): List<FieldDescriptor> =
        NoteDocumentation.participantFields(prefix).filterNot { it.path.endsWith(".email") }

    private fun participants() = noteResult().participants

    private fun performRead(template: String): ResultActions = mockMvc.perform(
        get(template, note)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .param("requestedBy", user)
            .param("turnId", DocsFixtures.AGENT_TURN_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun noteParameter() = tsidParameter("noteId", "노트의 13자리 TSID", note)

    private fun agendaFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.agendaId", "사전 안건의 13자리 TSID", agendaId),
        fieldWithPath("$prefix.content").description("안건 내용")
            .docsField(JsonFieldType.STRING, example = "배포 일정 확인", minLength = 1),
        tsidField("$prefix.createdBy", "만든 사람의 사용자 ID", user),
        instantField("$prefix.createdAt", "만든 시각"),
    )

    private fun noteResult() = NoteResult(
        note,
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
        NoteUserInfo(user, DocsFixtures.MEMBER_NAME, DocsFixtures.MEMBER_EMAIL, NoteDocumentation.PARTICIPANT_IMAGE),
        listOf(
            NoteParticipantInfo(
                participantId = DocsFixtures.PARTICIPANT_ID,
                userId = user,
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
        ),
    )

    private companion object {
        const val AGENDA_PATH = "/internal/v1/notes/{noteId}/agendas/{agendaId}"
    }
}
