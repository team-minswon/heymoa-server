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
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 계정 없는 참여자. 계정 참여자의 전체 교체([NoteParticipantController])와 **경로를 나눕니다** —
 * 한 요청에 섞으면 멤버를 하나 바꿀 때마다 임시 참여자가 함께 지워집니다.
 */
@RestController
class NoteGuestParticipantController(
    private val createNoteGuestParticipantService: CreateNoteGuestParticipantService,
    private val replaceNoteGuestParticipantsService: ReplaceNoteGuestParticipantsService,
) {
    /**
     * 이름으로 만들어 이 회의에 곧바로 넣습니다.
     *
     * 응답은 그 회의의 참여자 전원과 **방금 만든 참여 기록**입니다. 같은 이름을 막지
     * 않으므로 목록만으로는 어느 것이 방금 만든 것인지 가릴 수 없습니다.
     */
    @PostMapping("/v1/notes/{noteId}/participants/guests")
    fun createNoteGuestParticipant(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: NoteGuestParticipantRequest,
    ): ResponseEntity<AppResponse<CreatedNoteGuestParticipantResponse>> {
        val command = CreateNoteGuestParticipantCommand(principal.userId, noteId, request.displayName)
        val response = CreatedNoteGuestParticipantResponse.from(createNoteGuestParticipantService(command))

        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    /** 이미 있는 임시 참여자로 전체 교체합니다. 빈 배열이면 이 회의의 임시 참여자를 전원 뺍니다. */
    @PutMapping("/v1/notes/{noteId}/participants/guests")
    fun replaceNoteGuestParticipants(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: NoteGuestParticipantsRequest,
    ): ResponseEntity<AppResponse<NoteParticipantListResponse>> {
        val command = ReplaceNoteGuestParticipantsCommand(principal.userId, noteId, request.guestIds)
        val participants = replaceNoteGuestParticipantsService(command)
        val response = NoteParticipantListResponse(participants.map(NoteParticipantResponse::from))

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
