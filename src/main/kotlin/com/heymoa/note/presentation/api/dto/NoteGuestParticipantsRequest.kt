package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.Size

data class NoteGuestParticipantsRequest(
    // NoteParticipantsRequest 와 같은 상한을 쓴다 — 한 회의의 참여자 수라는 같은 값이다.
    @field:Size(max = NoteParticipantsRequest.MAX_PARTICIPANTS)
    val guestIds: List<String>,
)
