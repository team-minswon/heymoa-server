package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.ReplaceNoteGuestParticipantsService
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.presentation.api.dto.CreatedNoteGuestParticipantResponse
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantRequest
import com.heymoa.note.presentation.api.dto.NoteGuestParticipantsRequest
import com.heymoa.note.presentation.api.dto.NoteParticipantListResponse
import com.heymoa.note.presentation.api.dto.NoteParticipantResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class NoteGuestParticipantController(
    private val createNoteGuestParticipantService: CreateNoteGuestParticipantService,
    private val replaceNoteGuestParticipantsService: ReplaceNoteGuestParticipantsService,
) {
    @PostMapping("/v1/notes/{noteId}/participants/guests")
    fun createNoteGuestParticipant(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody request: NoteGuestParticipantRequest,
    ): ResponseEntity<AppResponse<CreatedNoteGuestParticipantResponse>> {
        val command = CreateNoteGuestParticipantCommand(principal.userId, noteId, request.displayName)
        val response = CreatedNoteGuestParticipantResponse.from(createNoteGuestParticipantService(command))

        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @PutMapping("/v1/notes/{noteId}/participants/guests")
    fun replaceNoteGuestParticipants(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody request: NoteGuestParticipantsRequest,
    ): ResponseEntity<AppResponse<NoteParticipantListResponse>> {
        val command =
            ReplaceNoteGuestParticipantsCommand(principal.userId, noteId, request.guestIds, request.expectedGuestIds)
        val participants = replaceNoteGuestParticipantsService(command)
        val response = NoteParticipantListResponse(participants.map(NoteParticipantResponse::from))

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
