package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.Size

data class NoteParticipantsRequest(
    @field:Size(max = MAX_PARTICIPANTS)
    val userIds: List<String>,
    // 이 목록을 만들 때 화면이 본 참여자입니다. 지금과 다르면 409, 없으면 비교하지 않습니다
    @field:Size(max = MAX_PARTICIPANTS)
    val expectedUserIds: List<String>? = null,
) {
    companion object {
        const val MAX_PARTICIPANTS = 200
    }
}
