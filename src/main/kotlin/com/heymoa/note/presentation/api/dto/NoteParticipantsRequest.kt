package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.Size

data class NoteParticipantsRequest(
    // 워크스페이스 멤버 수가 자연스러운 상한이지만, 신뢰 경계라 페이로드 자체를 막아 둔다.
    @field:Size(max = MAX_PARTICIPANTS)
    val userIds: List<String>,
) {
    companion object {
        const val MAX_PARTICIPANTS = 200
    }
}
