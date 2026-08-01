package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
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
    private val getNoteService: GetNoteService,
    private val updateNoteService: UpdateNoteService,
    private val deleteNoteService: DeleteNoteService,
) {
    @PostMapping("/v1/projects/{projectId}/notes")
    fun createNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val command = CreateNoteCommand(principal.userId, projectId, request.title)
        val result = createNoteService(command)
        val response = NoteResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/projects/{projectId}/notes")
    fun getNotes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val results = getNotesService(principal.userId, projectId)
        val notes = results.map(NoteListItemResponse::from)
        val response = NoteListResponse(notes)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @GetMapping("/v1/notes/{noteId}")
    fun getNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val result = getNoteService(principal.userId, noteId)
        val response = NoteResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @PatchMapping("/v1/notes/{noteId}")
    fun updateNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: NoteRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val command = UpdateNoteCommand(principal.userId, noteId, request.title)
        val result = updateNoteService(command)
        val response = NoteResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @DeleteMapping("/v1/notes/{noteId}")
    fun deleteNote(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<Void> {
        deleteNoteService(principal.userId, noteId)

        return ResponseEntity.noContent().build()
    }
}
