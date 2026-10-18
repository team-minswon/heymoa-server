package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.PatchNoteHandler
import com.heymoa.note.application.ReplaceNoteGuestParticipantsService
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.presentation.api.dto.InternalCreatedNoteGuestParticipantResponse
import com.heymoa.note.presentation.api.dto.InternalNoteParticipantListResponse
import com.heymoa.note.presentation.api.dto.InternalNoteResponse
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantRequest
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantsRequest
import com.heymoa.note.presentation.api.dto.NoteParticipantsRequest
import com.heymoa.note.presentation.api.dto.NoteRequest
import com.heymoa.note.presentation.api.dto.PatchNoteRequest
import com.heymoa.shared.application.FieldPatch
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
 * 앱 안 에이전트가 사용자 이름으로 읽고 쓰는 노트·참여자입니다. 공개 경로를 거울로 옮겼습니다.
 *
 * 노트 수정 쓰기는 판 대신 승인 카드에 보인 바뀌기 전 값을 받아 바꾼 필드만 덮어씁니다. 참여자 지정은 공개 경로와
 * 같은 요청이고 보낸 목록으로 통째로 덮어씁니다. 에이전트는 `expected*` 를 보내지 않으므로 비교 없이 덮습니다.
 */
@AgentApi
@RestController
class InternalNoteAgentController(
    private val getNoteService: GetNoteService,
    private val createNoteService: CreateNoteService,
    private val patchNote: PatchNoteHandler,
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
        val title = FieldPatch(request::title.name, request.title.value, request.title.before)
        val patched = patchNote(PatchNoteCommand(requestedBy, noteId, title))
        val response = AgentWriteResponse.patched(
            InternalNoteResponse.from(patched.result),
            AgentWriteTargetKind.NOTE,
            noteId,
            patched.overwritten,
        )
        return ResponseEntity.ok(AppResponse.success(response))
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
