package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.Size

data class NoteGuestParticipantsRequest(
    // NoteParticipantsRequest 와 같은 상한을 쓴다 — 한 회의의 참여자 수라는 같은 값이다.
    @field:Size(max = NoteParticipantsRequest.MAX_PARTICIPANTS)
    val guestIds: List<String>,
    // 이 목록을 만들 때 화면이 본 임시 참여자. 지금과 다르면 409 다 — 없으면 비교하지 않는다 (APP-777)
    @field:Size(max = NoteParticipantsRequest.MAX_PARTICIPANTS)
    val expectedGuestIds: List<String>? = null,
)
