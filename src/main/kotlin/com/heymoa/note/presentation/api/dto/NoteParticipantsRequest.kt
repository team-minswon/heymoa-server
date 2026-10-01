package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.Size

data class NoteParticipantsRequest(
    // 워크스페이스 멤버 수가 자연스러운 상한이지만, 신뢰 경계라 페이로드 자체를 막아 둔다.
    @field:Size(max = MAX_PARTICIPANTS)
    val userIds: List<String>,
    // 이 목록을 만들 때 화면이 본 참여자. 지금과 다르면 409 다 — 없으면 비교하지 않는다 (APP-777)
    @field:Size(max = MAX_PARTICIPANTS)
    val expectedUserIds: List<String>? = null,
) {
    companion object {
        const val MAX_PARTICIPANTS = 200
    }
}
