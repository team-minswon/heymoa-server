package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.presentation.api.dto.NoteListItemResponse
import com.heymoa.note.presentation.api.dto.NoteListResponse
import com.heymoa.note.presentation.api.dto.NoteRequest
import com.heymoa.note.presentation.api.dto.NoteResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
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
    private val getNoteService: GetNoteService,
    private val updateNoteService: UpdateNoteService,
) {
    @PostMapping("/v1/projects/{projectId}/notes")
    fun createNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val result = createNoteService(CreateNoteCommand(principal.userId, projectId, request.title))
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(NoteResponse.from(result)))
    }

    @GetMapping("/v1/projects/{projectId}/notes")
    fun getNotes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val notes = getNotesService(principal.userId, projectId).map(NoteListItemResponse::from)
        return ResponseEntity.ok(AppResponse.success(NoteListResponse(notes)))
    }

    @GetMapping("/v1/notes/{noteId}")
    fun getNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<NoteResponse>> = ResponseEntity.ok(
        AppResponse.success(NoteResponse.from(getNoteService(principal.userId, noteId))),
    )

    @PatchMapping("/v1/notes/{noteId}")
    fun updateNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> = ResponseEntity.ok(
        AppResponse.success(
            NoteResponse.from(
                UpdateNoteCommand(principal.userId, noteId, request.title).let(updateNoteService::invoke),
            ),
        ),
    )
}
