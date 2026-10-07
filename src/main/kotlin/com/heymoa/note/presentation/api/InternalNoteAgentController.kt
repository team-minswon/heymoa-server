package com.heymoa.note.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.AgentRead
import com.heymoa.agentchat.presentation.api.ApprovedAgentWrite
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.application.FieldPatch
import com.heymoa.common.presentation.api.response.AppResponse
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
import com.heymoa.note.application.dto.PatchNoteAgendaCommand
import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.presentation.api.dto.InternalCreatedNoteGuestParticipantResponse
import com.heymoa.note.presentation.api.dto.InternalNoteParticipantListResponse
import com.heymoa.note.presentation.api.dto.InternalNoteResponse
import com.heymoa.note.presentation.api.dto.NoteAgendaListResponse
import com.heymoa.note.presentation.api.dto.NoteAgendaRequest
import com.heymoa.note.presentation.api.dto.NoteAgendaResponse
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantRequest
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantsRequest
import com.heymoa.note.presentation.api.dto.NoteParticipantsRequest
import com.heymoa.note.presentation.api.dto.NoteRequest
import com.heymoa.note.presentation.api.dto.PatchNoteAgendaRequest
import com.heymoa.note.presentation.api.dto.PatchNoteRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 앱 안 에이전트가 사용자 이름으로 읽고 쓰는 노트·안건·참여자입니다. 공개 경로를 거울로 옮겼습니다.
 *
 * 수정 쓰기(노트·안건)는 판 대신 승인 카드에 보인 바뀌기 전 값을 받아 바꾼 필드만 덮어씁니다. 참여자 지정은 공개 경로와
 * 같은 요청이고 보낸 목록으로 통째로 덮어씁니다. 에이전트는 `expected*` 를 보내지 않으므로 비교 없이 덮습니다.
 */
@AgentApi
@RestController
class InternalNoteAgentController(
    private val getNoteService: GetNoteService,
    private val getAgendas: GetNoteAgendasService,
    private val createNoteService: CreateNoteService,
    private val patchNote: PatchNoteHandler,
    private val createAgenda: CreateNoteAgendaService,
    private val patchAgenda: PatchNoteAgendaHandler,
    private val deleteAgenda: DeleteNoteAgendaService,
    private val replaceParticipants: ReplaceNoteParticipantsService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val replaceGuestParticipants: ReplaceNoteGuestParticipantsService,
) {
    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}")
    fun getNote(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<InternalNoteResponse>> {
        val result = getNoteService(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(InternalNoteResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/agendas")
    fun getNoteAgendas(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<NoteAgendaListResponse>> {
        val agendas = getAgendas(requestedBy, noteId).map(NoteAgendaResponse::from)
        return ResponseEntity.ok(AppResponse.success(NoteAgendaListResponse(agendas)))
    }

    @ApprovedAgentWrite(AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @PostMapping("/internal/v1/projects/{projectId}/notes")
    fun createNote(
        @PathVariable projectId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<InternalNoteResponse>>> {
        val result = createNoteService(CreateNoteCommand(requestedBy, projectId, request.title))
        val response = AgentWriteResponse.of(
            InternalNoteResponse.from(result),
            AgentWriteTargetKind.NOTE,
            result.noteId,
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.NOTE_UPDATE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PatchMapping("/internal/v1/notes/{noteId}")
    fun updateNote(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: PatchNoteRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<InternalNoteResponse>>> {
        val title = FieldPatch(request.title.value, request.title.before)
        val patched = patchNote(PatchNoteCommand(requestedBy, noteId, title))
        val response = AgentWriteResponse.patched(
            InternalNoteResponse.from(patched.result),
            AgentWriteTargetKind.NOTE,
            noteId,
            patched.overwritten,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.AGENDA_CREATE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PostMapping("/internal/v1/notes/{noteId}/agendas")
    fun createNoteAgenda(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: NoteAgendaRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<NoteAgendaResponse>>> {
        val agenda = createAgenda(requestedBy, noteId, request.content)
        val response =
            AgentWriteResponse.of(NoteAgendaResponse.from(agenda), AgentWriteTargetKind.AGENDA, agenda.agendaId)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.AGENDA_UPDATE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PutMapping("/internal/v1/notes/{noteId}/agendas/{agendaId}")
    fun updateNoteAgenda(
        @PathVariable noteId: String,
        @PathVariable agendaId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: PatchNoteAgendaRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<NoteAgendaResponse>>> {
        val content = FieldPatch(request.content.value, request.content.before)
        val patched = patchAgenda(PatchNoteAgendaCommand(requestedBy, noteId, agendaId, content))
        val response = AgentWriteResponse.patched(
            NoteAgendaResponse.from(patched.result),
            AgentWriteTargetKind.AGENDA,
            agendaId,
            patched.overwritten,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    /** 지운 뒤에는 돌려줄 안건이 없어 `data` 없이 `target` 만 싣습니다. */
    @ApprovedAgentWrite(AgentWriteOperation.AGENDA_DELETE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @DeleteMapping("/internal/v1/notes/{noteId}/agendas/{agendaId}")
    fun deleteNoteAgenda(
        @PathVariable noteId: String,
        @PathVariable agendaId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<AgentWriteResponse<Nothing?>>> {
        deleteAgenda(requestedBy, noteId, agendaId)
        return ResponseEntity.ok(
            AppResponse.success(AgentWriteResponse.of(null, AgentWriteTargetKind.AGENDA, agendaId)),
        )
    }

    @ApprovedAgentWrite(
        AgentWriteOperation.NOTE_PARTICIPANTS_REPLACE,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PutMapping("/internal/v1/notes/{noteId}/participants")
    fun replaceNoteParticipants(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: NoteParticipantsRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<InternalNoteParticipantListResponse>>> {
        val command = ReplaceNoteParticipantsCommand(requestedBy, noteId, request.userIds, request.expectedUserIds)
        val participants = replaceParticipants(command)
        val response = AgentWriteResponse.of(
            InternalNoteParticipantListResponse.from(participants),
            AgentWriteTargetKind.NOTE_PARTICIPANTS,
            noteId,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(
        AgentWriteOperation.NOTE_GUEST_PARTICIPANT_CREATE,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PostMapping("/internal/v1/notes/{noteId}/participants/guests")
    fun createNoteGuestParticipant(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: NoteGuestParticipantRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<InternalCreatedNoteGuestParticipantResponse>>> {
        val created =
            createGuestParticipant(CreateNoteGuestParticipantCommand(requestedBy, noteId, request.displayName))
        val response = AgentWriteResponse.of(
            InternalCreatedNoteGuestParticipantResponse.from(created),
            AgentWriteTargetKind.NOTE_PARTICIPANTS,
            noteId,
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @ApprovedAgentWrite(
        AgentWriteOperation.NOTE_GUEST_PARTICIPANTS_REPLACE,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PutMapping("/internal/v1/notes/{noteId}/participants/guests")
    fun replaceNoteGuestParticipants(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: NoteGuestParticipantsRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<InternalNoteParticipantListResponse>>> {
        val command =
            ReplaceNoteGuestParticipantsCommand(requestedBy, noteId, request.guestIds, request.expectedGuestIds)
        val response = AgentWriteResponse.of(
            InternalNoteParticipantListResponse.from(replaceGuestParticipants(command)),
            AgentWriteTargetKind.NOTE_PARTICIPANTS,
            noteId,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
