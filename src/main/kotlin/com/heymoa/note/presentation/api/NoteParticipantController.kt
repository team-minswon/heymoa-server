package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.presentation.api.dto.NoteParticipantListResponse
import com.heymoa.note.presentation.api.dto.NoteParticipantResponse
import com.heymoa.note.presentation.api.dto.NoteParticipantsRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class NoteParticipantController(private val replaceNoteParticipantsService: ReplaceNoteParticipantsService) {
    /** 부분 추가·삭제가 아니라 전체 교체다. 빈 배열이면 참여자를 전원 지운다. */
    @PutMapping("/v1/notes/{noteId}/participants")
    fun replaceNoteParticipants(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: NoteParticipantsRequest,
    ): ResponseEntity<AppResponse<NoteParticipantListResponse>> {
        val command = ReplaceNoteParticipantsCommand(principal.userId, noteId, request.userIds)
        val participants = replaceNoteParticipantsService(command)
        val response = NoteParticipantListResponse(participants.map(NoteParticipantResponse::from))

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
