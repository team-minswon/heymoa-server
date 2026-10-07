package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.GetWorkspaceNotesService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.presentation.api.dto.NoteListItemResponse
import com.heymoa.note.presentation.api.dto.NoteListResponse
import com.heymoa.note.presentation.api.dto.NoteRequest
import com.heymoa.note.presentation.api.dto.NoteResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class NoteController(
    private val createNoteService: CreateNoteService,
    private val getNotesService: GetNotesService,
    private val getWorkspaceNotesService: GetWorkspaceNotesService,
    private val getNoteService: GetNoteService,
    private val updateNoteService: UpdateNoteService,
    private val deleteNoteService: DeleteNoteService,
) {
    @PostMapping("/v1/projects/{projectId}/notes")
    fun createNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable projectId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val command = CreateNoteCommand(principal.userId, projectId, request.title)
        val result = createNoteService(command)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(NoteResponse.from(result)))
    }

    @GetMapping("/v1/projects/{projectId}/notes")
    fun getNotes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable projectId: String,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val results = getNotesService(principal.userId, projectId)
        val notes = results.map(NoteListItemResponse::from)
        return ResponseEntity.ok(AppResponse.success(NoteListResponse(notes)))
    }

    /**
     * 워크스페이스 전체의 회의 목록. 프로젝트 단위 경로는 **남긴다** — 경로 템플릿을 POST 와
     * 공유해 GET 만 지워도 경로 수가 안 줄고, 프로젝트 하나만 보는 화면이 따로 있다.
     */
    @GetMapping("/v1/workspaces/{workspaceId}/notes")
    fun getWorkspaceNotes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val results = getWorkspaceNotesService(principal.userId, workspaceId)
        val notes = results.map(NoteListItemResponse::from)
        return ResponseEntity.ok(AppResponse.success(NoteListResponse(notes)))
    }

    @GetMapping("/v1/notes/{noteId}")
    fun getNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val result = getNoteService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteResponse.from(result)))
    }

    @PatchMapping("/v1/notes/{noteId}")
    fun updateNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val command = UpdateNoteCommand(principal.userId, noteId, request.title)
        val result = updateNoteService(command)
        return ResponseEntity.ok(AppResponse.success(NoteResponse.from(result)))
    }

    @DeleteMapping("/v1/notes/{noteId}")
    fun deleteNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<Void> {
        deleteNoteService(principal.userId, noteId)

        return ResponseEntity.noContent().build()
    }
}
