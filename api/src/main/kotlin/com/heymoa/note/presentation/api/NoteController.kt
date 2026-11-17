package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.common.presentation.api.validation.DbInstant
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.GetWorkspaceNotesService
import com.heymoa.note.application.UpdateNoteContextService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.note.application.dto.UpdateNoteContextCommand
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.presentation.api.dto.NoteContextRequest
import com.heymoa.note.presentation.api.dto.NoteListResponse
import com.heymoa.note.presentation.api.dto.NoteRequest
import com.heymoa.note.presentation.api.dto.NoteResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class NoteController(
    private val createNoteService: CreateNoteService,
    private val getNotesService: GetNotesService,
    private val getWorkspaceNotesService: GetWorkspaceNotesService,
    private val getNoteService: GetNoteService,
    private val updateNoteService: UpdateNoteService,
    private val updateNoteContextService: UpdateNoteContextService,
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
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) @DbInstant afterSortedAt: Instant?,
        @RequestParam(required = false) afterNoteId: String?,
        @RequestParam(required = false) meetingStatus: MeetingStatus?,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val page = getNotesService(principal.userId, projectId, limit, afterSortedAt, afterNoteId, meetingStatus)
        return ResponseEntity.ok(AppResponse.success(NoteListResponse.from(page)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/notes")
    fun getWorkspaceNotes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) @DbInstant afterSortedAt: Instant?,
        @RequestParam(required = false) afterNoteId: String?,
        @RequestParam(required = false) meetingStatus: MeetingStatus?,
    ): ResponseEntity<AppResponse<NoteListResponse>> {
        val page =
            getWorkspaceNotesService(principal.userId, workspaceId, limit, afterSortedAt, afterNoteId, meetingStatus)
        return ResponseEntity.ok(AppResponse.success(NoteListResponse.from(page)))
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

    @PutMapping("/v1/notes/{noteId}/context")
    fun updateNoteContext(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody request: NoteContextRequest,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val command = UpdateNoteContextCommand(principal.userId, noteId, request.topic, request.background)
        val result = updateNoteContextService(command)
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

    private companion object {
        const val MAX_LIMIT = 100L
    }
}
